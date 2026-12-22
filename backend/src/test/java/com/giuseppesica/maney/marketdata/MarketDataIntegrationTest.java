package com.giuseppesica.maney.marketdata;

import static com.giuseppesica.maney.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.dto.ValidIsin;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.model.ProductType;
import com.giuseppesica.maney.marketdata.service.DailyClose;
import com.giuseppesica.maney.marketdata.service.FxRateProvider;
import com.giuseppesica.maney.marketdata.service.InstrumentCandidate;
import com.giuseppesica.maney.marketdata.service.InstrumentCatalog;
import com.giuseppesica.maney.marketdata.service.LatestPrice;
import com.giuseppesica.maney.marketdata.service.MarketDataService;
import com.giuseppesica.maney.marketdata.service.MarketDataStore;
import com.giuseppesica.maney.marketdata.service.MarketDataUnavailableException;
import com.giuseppesica.maney.marketdata.service.PriceKey;
import com.giuseppesica.maney.marketdata.service.PriceProvider;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.marketdata.service.PriceTarget;
import com.giuseppesica.maney.marketdata.service.Quote;
import com.giuseppesica.maney.marketdata.service.ReferenceRate;
import com.giuseppesica.maney.marketdata.service.ResolvedInstrument;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestInstruments;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The instrument catalog and the market-data refreshes against a real Postgres, with fake providers in place of the
 * real ones (market data is disabled in tests, so no real provider exists and nothing refreshes on its own).
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, MarketDataIntegrationTest.FakeProviders.class})
class MarketDataIntegrationTest {

    private static final AtomicInteger NEXT_ISIN = new AtomicInteger(100_000_000);
    private static final ZoneId ROME = ZoneId.of("Europe/Rome");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private FakePriceProvider prices;

    @Autowired
    private FakeFxRateProvider fx;

    @Autowired
    private MarketDataService marketData;

    @Autowired
    private MarketDataStore store;

    @Autowired
    private PriceService priceService;

    @Autowired
    private InstrumentPriceDailyRepository dailyPrices;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private InstrumentRepository instruments;

    @Autowired
    private InstrumentCatalog catalog;

    private Api.User user;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        prices.reset();
    }

    /** A fresh, valid ISIN: instruments are global, so every test needs its own. */
    static String newIsin() {
        String base = "XS" + NEXT_ISIN.incrementAndGet();
        ValidIsin.Validator validator = new ValidIsin.Validator();
        for (int d = 0; d <= 9; d++) {
            if (validator.isValid(base + d, null)) {
                return base + d;
            }
        }
        throw new IllegalStateException();
    }

    private long create(String isin, String symbol) throws Exception {
        return TestInstruments.add(instruments, user, isin, symbol);
    }

    /** Moves the instrument to another listing, as the resolution job does when justETF's choice changes. */
    private void moveTo(long id, String symbol) {
        catalog.applyResolution(
                id,
                new ResolvedInstrument("Fund", ProductType.ETF, AssetClass.EQUITY, symbol, null, "EUR", true),
                Instant.now());
    }

    /** Refreshes every quote, as the job does, and lists the user's instruments. */
    private ResultActions refreshed() throws Exception {
        marketData.refreshAllQuotes();
        return user.get("/api/instruments").andExpect(status().isOk());
    }

    private static String of(long id, String field) {
        return "$[?(@.id == %d)].%s".formatted(id, field);
    }

    private static Quote quote(String key, String price, String at) {
        return new Quote(key, new BigDecimal(price), "EUR", null, Instant.parse(at));
    }

    @Test
    void loginIsRequired() throws Exception {
        mvc.perform(get("/api/instruments")).andExpect(status().isUnauthorized());
    }

    @Test
    void refreshStoresTheQuoteAndTodaysPrice() throws Exception {
        long id = create(newIsin(), "REFRESH.AS");
        // 23:30 UTC is already the next day in the market zone (Europe/Rome).
        prices.quotes.put(
                "REFRESH.AS",
                new Quote(
                        "REFRESH.AS",
                        new BigDecimal("101.234567"),
                        "USD",
                        new BigDecimal("100.5"),
                        Instant.parse("2026-12-09T23:30:00Z")));

        refreshed()
                .andExpect(jsonPath(of(id, "quote.price")).value(101.2346))
                .andExpect(jsonPath(of(id, "quote.currency")).value("USD"))
                .andExpect(jsonPath(of(id, "quote.previousClose")).value(100.5))
                .andExpect(jsonPath(of(id, "quote.quotedAt")).value("2026-12-09T23:30:00Z"))
                .andExpect(jsonPath(of(id, "quote.fetchedAt")).exists())
                .andExpect(jsonPath(of(id, "quote.source")).value("fake"));

        LatestPrice latest = priceService.latest(List.of(id)).get(id);
        assertThat(latest.price()).isEqualByComparingTo("101.234567");
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id))
                .extracting(InstrumentPriceDaily::getPriceDate)
                .containsExactly(LocalDate.of(2026, 12, 10));

        // A price under 1 keeps 6 decimals; a newer quote overwrites the quote and today's price.
        prices.quotes.put(
                "REFRESH.AS",
                new Quote(
                        "REFRESH.AS",
                        new BigDecimal("0.8765432"),
                        "USD",
                        new BigDecimal("0.9"),
                        Instant.parse("2026-12-10T10:00:00Z"),
                        "XTST"));
        refreshed()
                .andExpect(jsonPath(of(id, "quote.price")).value(0.876543))
                .andExpect(jsonPath(of(id, "quote.source")).value("XTST")); // the venue named by the quote
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id))
                .singleElement()
                .satisfies(p -> assertThat(p.getClose()).isEqualByComparingTo("0.876543"));

        // Without a symbol the provider is not asked.
        long noSymbol = create(newIsin(), null);
        marketData.refreshAllQuotes();
        assertThat(priceService.latest(List.of(noSymbol))).isEmpty();
    }

    @Test
    void pricesFetchedForAReplacedSymbolOrOlderThanTheStoredQuoteAreNotSaved() throws Exception {
        String isin = newIsin();
        long id = create(isin, "OLD.AS");
        Map<Long, String> snapshot = new java.util.HashMap<>();
        store.targets(PriceKey.SYMBOL).forEach((instrumentId, target) -> snapshot.put(instrumentId, target.key()));
        assertThat(snapshot).containsEntry(id, "OLD.AS");

        // The resolution moves the instrument to another listing while a refresh holds prices fetched for the old one.
        moveTo(id, "NEW.AS");
        Instant now = Instant.now();
        assertThat(store.saveQuote(
                        id,
                        PriceKey.SYMBOL,
                        snapshot.get(id),
                        quote("OLD.AS", "10", "2026-12-10T10:00:00Z"),
                        "fake",
                        now,
                        ROME))
                .isFalse();
        assertThat(store.saveHistory(
                        id,
                        PriceKey.SYMBOL,
                        snapshot.get(id),
                        List.of(new DailyClose(LocalDate.of(2024, 1, 2), BigDecimal.ONE, "EUR")),
                        now))
                .isFalse();
        assertThat(priceService.latest(List.of(id))).isEmpty();
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id)).isEmpty();
        assertThat(marketData.instrumentsNeedingHistory()).contains(id);

        // A slow refresh finishing after a newer one does not bring an older price back.
        assertThat(store.saveQuote(
                        id,
                        PriceKey.SYMBOL,
                        "NEW.AS",
                        quote("NEW.AS", "12", "2026-12-10T11:00:00Z"),
                        "fake",
                        now,
                        ROME))
                .isTrue();
        assertThat(store.saveQuote(
                        id,
                        PriceKey.SYMBOL,
                        "NEW.AS",
                        quote("NEW.AS", "11", "2026-12-10T10:30:00Z"),
                        "fake",
                        now,
                        ROME))
                .isFalse();
        assertThat(priceService.latest(List.of(id)).get(id).price()).isEqualByComparingTo("12");
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id))
                .singleElement()
                .satisfies(p -> assertThat(p.getClose()).isEqualByComparingTo("12"));
    }

    @Test
    void anInstrumentDeletedDuringARefreshDoesNotLoseTheOthers() throws Exception {
        long kept = create(newIsin(), "KEEP.MI");
        long deleted = create(newIsin(), "GONE.MI");
        prices.quotes.put("KEEP.MI", quote("KEEP.MI", "10", "2026-12-10T10:00:00Z"));
        prices.quotes.put("GONE.MI", quote("GONE.MI", "20", "2026-12-10T10:00:00Z"));
        // Deleted after the refresh read the instruments, while the provider is being asked.
        prices.onLatest = () -> {
            jdbc.update("delete from user_instrument where instrument_id = ?", deleted);
            jdbc.update("delete from instrument where id = ?", deleted);
        };

        marketData.refreshAllQuotes();

        assertThat(priceService.latest(List.of(kept, deleted))).containsOnlyKeys(kept);
    }

    @Test
    void refreshAndHistoryBackfill() throws Exception {
        long first = create(newIsin(), "JOB1.MI");
        long second = create(newIsin(), "JOB2.MI");
        long unknown = create(newIsin(), "UNKNOWN.MI");
        Instant at = Instant.parse("2026-12-10T10:00:00Z");
        prices.quotes.put("JOB1.MI", new Quote("JOB1.MI", new BigDecimal("10"), "EUR", null, at));
        prices.quotes.put("JOB2.MI", new Quote("JOB2.MI", new BigDecimal("20"), "EUR", null, at));

        assertThat(marketData.refreshAllQuotes()).isGreaterThanOrEqualTo(2);
        Map<Long, LatestPrice> latest = priceService.latest(List.of(first, second, unknown));
        assertThat(latest).containsOnlyKeys(first, second); // the unknown symbol is skipped
        assertThat(latest.get(second).price()).isEqualByComparingTo("20");

        prices.history.put(
                "JOB1.MI",
                List.of(
                        new DailyClose(LocalDate.of(2023, 12, 29), new BigDecimal("8"), "EUR"),
                        new DailyClose(LocalDate.of(2024, 1, 2), new BigDecimal("8.5"), "EUR"),
                        new DailyClose(LocalDate.of(2024, 1, 3), new BigDecimal("8.6"), "EUR")));
        assertThat(marketData.backfillHistory(first)).isEqualTo(2); // only from history-from (2024-01-01)
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(first))
                .extracting(InstrumentPriceDaily::getPriceDate)
                .containsExactly(LocalDate.of(2024, 1, 2), LocalDate.of(2024, 1, 3), LocalDate.of(2026, 12, 10));
        assertThat(marketData.instrumentsNeedingHistory()).doesNotContain(first).contains(second, unknown);

        prices.historyDown = true;
        assertThatThrownBy(() -> marketData.backfillHistory(second)).isInstanceOf(MarketDataUnavailableException.class);
        assertThat(marketData.instrumentsNeedingHistory()).contains(second); // still pending: retried later
        prices.historyDown = false;

        // A new symbol belongs to another listing: the old quote and history are dropped, the history is pending again.
        // An imported (manual) close belongs to the ISIN and stays.
        jdbc.update(
                "insert into instrument_price_daily (instrument_id, price_date, close, currency, source)"
                        + " values (?, ?, 7, 'EUR', 'MANUAL')",
                first,
                LocalDate.of(2023, 6, 30));
        moveTo(first, "JOB1.DE");
        assertThat(priceService.latest(List.of(first))).isEmpty();
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(first))
                .extracting(InstrumentPriceDaily::getPriceDate)
                .containsExactly(LocalDate.of(2023, 6, 30));
        assertThat(marketData.instrumentsNeedingHistory()).contains(first);
    }

    @Test
    void aProviderKeyedByIsinNeedsNoSymbolAndTakesThePreviousCloseFromStoredPrices() throws Exception {
        prices.key = PriceKey.ISIN;
        String isin = newIsin();
        long id = create(isin, null);
        jdbc.update(
                "insert into instrument_price_daily (instrument_id, price_date, close, currency) values (?, ?, ?, 'EUR')",
                id,
                LocalDate.of(2026, 12, 8),
                new BigDecimal("49.5"));
        jdbc.update(
                "insert into instrument_price_daily (instrument_id, price_date, close, currency) values (?, ?, ?, 'EUR')",
                id,
                LocalDate.of(2026, 12, 9),
                new BigDecimal("50"));
        prices.quotes.put(
                isin,
                new Quote(isin, new BigDecimal("51"), "EUR", null, Instant.parse("2026-12-10T15:34:51Z"), "XETR"));

        refreshed()
                .andExpect(jsonPath(of(id, "quote.price")).value(51.0))
                .andExpect(jsonPath(of(id, "quote.previousClose")).value(50.0)) // the last close before the quote's day
                .andExpect(jsonPath(of(id, "quote.source")).value("XETR"));

        // A new listing drops the quote (Google prices the listing), but the daily closes carry their currency and
        // stay.
        moveTo(id, "WHATEVER.DE");
        assertThat(priceService.latest(List.of(id))).isEmpty();
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id)).hasSize(3);
    }

    @Test
    void closesCaughtUpOnAreStoredFirstAndThePreviousCloseIsInTheQuotesCurrency() throws Exception {
        prices.key = PriceKey.ISIN;
        String isin = newIsin();
        long id = create(isin, null);
        jdbc.update(
                "insert into instrument_price_daily (instrument_id, price_date, close, currency) values (?, ?, ?, 'EUR')",
                id,
                LocalDate.of(2026, 12, 7),
                new BigDecimal("48"));
        // The provider caught up over two days: their last trades come with the quote.
        prices.quotes.put(
                isin,
                new Quote(
                        isin,
                        new BigDecimal("51"),
                        "EUR",
                        null,
                        Instant.parse("2026-12-10T09:00:10Z"),
                        "XETR",
                        List.of(
                                new DailyClose(LocalDate.of(2026, 12, 8), new BigDecimal("49"), "EUR"),
                                new DailyClose(LocalDate.of(2026, 12, 9), new BigDecimal("50.5"), "EUR"))));

        refreshed().andExpect(jsonPath(of(id, "quote.previousClose")).value(50.5));
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id))
                .extracting(
                        InstrumentPriceDaily::getPriceDate, p -> p.getClose().stripTrailingZeros())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(LocalDate.of(2026, 12, 7), new BigDecimal("48")),
                        org.assertj.core.groups.Tuple.tuple(LocalDate.of(2026, 12, 8), new BigDecimal("49")),
                        org.assertj.core.groups.Tuple.tuple(LocalDate.of(2026, 12, 9), new BigDecimal("50.5")),
                        org.assertj.core.groups.Tuple.tuple(LocalDate.of(2026, 12, 10), new BigDecimal("51")));

        // Only a USD trade the next day: yesterday's EUR close is no previous close for it (no bogus day change).
        prices.quotes.put(
                isin,
                new Quote(isin, new BigDecimal("60"), "USD", null, Instant.parse("2026-12-11T09:00:00Z"), "XETR"));
        refreshed().andExpect(jsonPath(of(id, "quote.currency")).value("USD"));
        assertThat(priceService.latest(List.of(id)).get(id).previousClose()).isNull();
    }

    @Test
    void storedQuotesAreKeptForTheDayChartForFourteenDays() throws Exception {
        String isin = newIsin();
        long id = create(isin, "INTRA.AS");
        Instant now = Instant.now();
        Instant from = Instant.parse("2000-01-01T00:00:00Z");
        Instant to = Instant.parse("2000-02-01T00:00:00Z");

        assertThat(store.saveQuote(
                        id,
                        PriceKey.SYMBOL,
                        "INTRA.AS",
                        quote("INTRA.AS", "10", "2000-01-03T10:00:00Z"),
                        "fake",
                        now,
                        ROME))
                .isTrue();
        // The same quote time again: the latest quote is rewritten, the intraday row stays as first stored.
        assertThat(store.saveQuote(
                        id,
                        PriceKey.SYMBOL,
                        "INTRA.AS",
                        quote("INTRA.AS", "10.5", "2000-01-03T10:00:00Z"),
                        "fake",
                        now,
                        ROME))
                .isTrue();
        assertThat(store.saveQuote(
                        id,
                        PriceKey.SYMBOL,
                        "INTRA.AS",
                        quote("INTRA.AS", "11", "2000-01-12T10:00:00Z"),
                        "fake",
                        now,
                        ROME))
                .isTrue();
        // Not stored, so not kept either: older than the latest quote, or fetched for another symbol.
        assertThat(store.saveQuote(
                        id,
                        PriceKey.SYMBOL,
                        "INTRA.AS",
                        quote("INTRA.AS", "9", "2000-01-05T10:00:00Z"),
                        "fake",
                        now,
                        ROME))
                .isFalse();
        assertThat(store.saveQuote(
                        id,
                        PriceKey.SYMBOL,
                        "OTHER.AS",
                        quote("OTHER.AS", "12", "2000-01-13T10:00:00Z"),
                        "fake",
                        now,
                        ROME))
                .isFalse();

        assertThat(priceService.intraday(List.of(id), from, to))
                .extracting(
                        p -> p.quotedAt().toString(),
                        p -> p.price().stripTrailingZeros().toPlainString())
                .containsExactly(tuple("2000-01-03T10:00:00Z", "10"), tuple("2000-01-12T10:00:00Z", "11"));
        assertThat(priceService.intraday(List.of(id), Instant.parse("2000-01-04T00:00:00Z"), to))
                .singleElement()
                .satisfies(p -> assertThat(p.currency()).isEqualTo("EUR"));

        // Retention: 100 days before 2000-04-15 is 2000-01-06.
        assertThat(store.deleteOldIntradayQuotes(Instant.parse("2000-04-15T00:00:00Z")))
                .isGreaterThanOrEqualTo(1);
        assertThat(priceService.intraday(List.of(id), from, to))
                .extracting(p -> p.quotedAt().toString())
                .containsExactly("2000-01-12T10:00:00Z");

        // A new symbol is another listing: its old quotes go, like the latest quote.
        moveTo(id, "NEW.AS");
        assertThat(priceService.intraday(List.of(id), from, to)).isEmpty();
    }

    @Test
    void fxRatesAreLoadedIncrementallyAndConvertToEur() {
        fx.rates.addAll(List.of(
                new ReferenceRate(LocalDate.of(2025, 3, 3), "USD", new BigDecimal("1.0811")),
                new ReferenceRate(LocalDate.of(2025, 3, 3), "GBP", new BigDecimal("0.85")),
                new ReferenceRate(LocalDate.of(2025, 3, 4), "USD", new BigDecimal("1.0795"))));

        assertThat(marketData.fxRatesStale()).isTrue();
        assertThat(marketData.refreshFxRates()).isEqualTo(3);
        assertThat(fx.requestedFrom).containsExactly(LocalDate.of(2024, 1, 1)); // empty table: full history

        assertThat(marketData.refreshFxRates()).isZero();
        assertThat(fx.requestedFrom).last().isEqualTo(LocalDate.of(2025, 3, 5)); // then only after the latest day

        assertThat(priceService.toEur(new BigDecimal("108.11"), "USD", LocalDate.of(2025, 3, 3)))
                .hasValueSatisfying(eur -> assertThat(eur).isEqualByComparingTo("100"));
        // A weekend or holiday uses the last rate before it.
        assertThat(priceService.toEur(new BigDecimal("107.95"), "USD", LocalDate.of(2025, 3, 8)))
                .hasValueSatisfying(eur -> assertThat(eur).isEqualByComparingTo("100"));
        assertThat(priceService.toEur(new BigDecimal("85"), "GBP", LocalDate.of(2025, 3, 4)))
                .hasValueSatisfying(eur -> assertThat(eur).isEqualByComparingTo("100"));
        assertThat(priceService.toEur(BigDecimal.TEN, "USD", LocalDate.of(2025, 3, 2)))
                .isEmpty();
        assertThat(priceService.toEur(BigDecimal.TEN, "CHF", LocalDate.of(2025, 3, 4)))
                .isEmpty();
        assertThat(priceService.toEur(BigDecimal.TEN, "EUR", LocalDate.of(2000, 1, 1)))
                .hasValue(BigDecimal.TEN);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeProviders {

        @Bean
        FakePriceProvider fakePriceProvider() {
            return new FakePriceProvider();
        }

        @Bean
        FakeFxRateProvider fakeFxRateProvider() {
            return new FakeFxRateProvider();
        }
    }

    /**
     * Answers from in-memory maps. {@code down} simulates an unreachable provider, {@code historyDown} a failing
     * history; {@code gate}, when set, holds {@code latest} until the test releases it.
     */
    static class FakePriceProvider implements PriceProvider {

        final Map<String, Quote> quotes = new ConcurrentHashMap<>();
        final Map<String, List<DailyClose>> history = new ConcurrentHashMap<>();
        final AtomicInteger latestCalls = new AtomicInteger();
        final AtomicInteger historyCalls = new AtomicInteger();
        final AtomicInteger historyRunning = new AtomicInteger();
        final AtomicInteger maxHistoryRunning = new AtomicInteger();
        volatile PriceKey key = PriceKey.SYMBOL;
        volatile boolean down;
        volatile boolean historyDown;
        volatile CountDownLatch gate;
        volatile Runnable onLatest = () -> {};
        volatile boolean catchingUp;

        void reset() {
            key = PriceKey.SYMBOL;
            down = false;
            historyDown = false;
            gate = null;
            onLatest = () -> {};
            catchingUp = false;
        }

        @Override
        public String name() {
            return "fake";
        }

        @Override
        public boolean catchingUp() {
            return catchingUp;
        }

        @Override
        public PriceKey key() {
            return key;
        }

        @Override
        public Map<String, Quote> latest(Collection<PriceTarget> targets) {
            latestCalls.incrementAndGet();
            onLatest.run();
            CountDownLatch g = gate;
            if (g != null) {
                try {
                    g.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (down) {
                return Map.of();
            }
            return targets.stream()
                    .map(PriceTarget::key)
                    .distinct()
                    .filter(quotes::containsKey)
                    .collect(Collectors.toMap(k -> k, quotes::get));
        }

        @Override
        public List<DailyClose> history(String key, LocalDate from) {
            historyCalls.incrementAndGet();
            maxHistoryRunning.accumulateAndGet(historyRunning.incrementAndGet(), Math::max);
            try {
                Thread.sleep(20); // long enough for overlapping calls to show
                if (down || historyDown) {
                    throw new MarketDataUnavailableException("down");
                }
                return history.getOrDefault(key, List.of()).stream()
                        .filter(c -> !c.date().isBefore(from))
                        .toList();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MarketDataUnavailableException("interrupted");
            } finally {
                historyRunning.decrementAndGet();
            }
        }

        @Override
        public List<InstrumentCandidate> search(String query) {
            if (down) {
                throw new MarketDataUnavailableException("down");
            }
            return List.of(new InstrumentCandidate(null, null, "Xetra", null, "EUR"));
        }
    }

    static class FakeFxRateProvider implements FxRateProvider {

        final List<ReferenceRate> rates = new CopyOnWriteArrayList<>();
        final List<LocalDate> requestedFrom = new CopyOnWriteArrayList<>();

        @Override
        public List<ReferenceRate> rates(LocalDate from) {
            requestedFrom.add(from);
            return new ArrayList<>(
                    rates.stream().filter(r -> !r.date().isBefore(from)).toList());
        }
    }
}
