package com.giuseppesica.maney.marketdata;

import static com.giuseppesica.maney.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.dto.ValidIsin;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.service.DailyClose;
import com.giuseppesica.maney.marketdata.service.FxRateProvider;
import com.giuseppesica.maney.marketdata.service.InstrumentCandidate;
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
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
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

    static String instrument(String isin, String symbol) {
        return """
                {"isin":"%s","name":"Fund %s","symbol":%s,"currency":"EUR","assetClass":"EQUITY"}""".formatted(isin, isin, symbol == null ? "null" : "\"" + symbol + "\"");
    }

    private long create(String isin, String symbol) throws Exception {
        return id(user.post("/api/instruments", instrument(isin, symbol)).andExpect(status().isCreated()));
    }

    private static Quote quote(String key, String price, String at) {
        return new Quote(key, new BigDecimal(price), "EUR", null, Instant.parse(at));
    }

    @Test
    void instrumentsAreCreatedListedUpdatedAndDeleted() throws Exception {
        String isin = newIsin();
        long id = id(user.post("/api/instruments", """
                        {"isin":"%s","name":"  iShares Core MSCI World ","symbol":"IWDA.AS","exchange":"AMS",
                         "currency":"EUR","assetClass":"EQUITY"}""".formatted(isin.toLowerCase()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.isin").value(isin))
                .andExpect(jsonPath("$.name").value("iShares Core MSCI World"))
                .andExpect(jsonPath("$.symbol").value("IWDA.AS"))
                .andExpect(jsonPath("$.taxRate").value(0.26))
                .andExpect(jsonPath("$.quote").value(nullValue())));

        // Global reference data: another user sees the same catalog.
        new Api(mvc)
                .newUser()
                .get("/api/instruments")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].isin", hasItem(isin)));

        user.put("/api/instruments/" + id, """
                        {"isin":"%s","name":"BTP Italia","symbol":null,"currency":"EUR","assetClass":"BOND","taxRate":0.125}""".formatted(isin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("BTP Italia"))
                .andExpect(jsonPath("$.symbol").value(nullValue()))
                .andExpect(jsonPath("$.exchange").value(nullValue()))
                .andExpect(jsonPath("$.assetClass").value("BOND"))
                .andExpect(jsonPath("$.taxRate").value(0.125));
        user.put("/api/instruments/" + id, instrument(newIsin(), null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("The ISIN of an instrument cannot be changed"));

        user.delete("/api/instruments/" + id).andExpect(status().isNoContent());
        user.put("/api/instruments/" + id, instrument(isin, null)).andExpect(status().isNotFound());
        user.delete("/api/instruments/" + id).andExpect(status().isNotFound());
        user.post("/api/instruments/" + id + "/refresh", "").andExpect(status().isNotFound());
    }

    @Test
    void requestsAreValidated() throws Exception {
        user.post("/api/instruments", instrument("IE00B4L5Y984", null)) // wrong check digit
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.isin").exists());
        user.post("/api/instruments", instrument("IE00B4L5Y98", null)).andExpect(status().isBadRequest());
        user.post("/api/instruments", """
                        {"isin":"%s","name":"X","currency":"eur","assetClass":"EQUITY"}""".formatted(newIsin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.currency").exists());
        user.post("/api/instruments", """
                        {"isin":"%s","name":"X","currency":"EUR","assetClass":"EQUITY","taxRate":1.5}""".formatted(newIsin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.taxRate").exists());
        user.post("/api/instruments", """
                        {"isin":"%s","name":"X","currency":"EUR"}""".formatted(newIsin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.assetClass").exists());
        // Symbols end up in log lines: no spaces, line breaks or other characters a provider symbol never has.
        for (String symbol : List.of("IWDA AS", "IWDA.AS\\nFAKE LOG LINE", "A/B", " ")) {
            user.post("/api/instruments", instrument(newIsin(), symbol))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors.symbol").exists());
        }
        create(newIsin(), "^GSPC");
        create(newIsin(), "EURUSD=X");
        create(newIsin(), "BRK-B_1.L");

        String isin = newIsin();
        create(isin, null);
        user.post("/api/instruments", instrument(isin, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_ISIN"))
                .andExpect(jsonPath("$.detail").value("An instrument with ISIN " + isin + " already exists"));
    }

    @Test
    void theManualHistoryLoadNeedsAProviderWithJustEtfHistory() throws Exception {
        // The fake provider here has its own history (like Yahoo), not justETF's.
        long id = create(newIsin(), "HIST.DE");
        user.post("/api/instruments/" + id + "/history", "").andExpect(status().isConflict());
    }

    @Test
    void loginIsRequired() throws Exception {
        mvc.perform(get("/api/instruments")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/instruments/lookup?q=IWDA")).andExpect(status().isUnauthorized());
    }

    @Test
    void anInstrumentUsedByTradesCannotBeDeleted() throws Exception {
        long instrumentId = create(newIsin(), null);
        long account = id(user.post("/api/accounts", """
                        {"name":"Broker","type":"CHECKING","currency":"EUR"}""").andExpect(status().isCreated()));
        long transaction =
                id(user.post("/api/transactions", """
                        {"date":"2026-01-05","kind":"EXPENSE","amount":100,"fromAccountId":%d}""".formatted(account)).andExpect(status().isCreated()));
        jdbc.update(
                "insert into trade (transaction_id, instrument_id, side, quantity, amount) values (?, ?, 'BUY', 1, 100)",
                transaction,
                instrumentId);

        user.delete("/api/instruments/" + instrumentId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSTRUMENT_IN_USE"))
                .andExpect(jsonPath("$.detail").value("The instrument is used by 1 trade(s)"));

        jdbc.update("delete from trade where transaction_id = ?", transaction);
        user.delete("/api/instruments/" + instrumentId).andExpect(status().isNoContent());
    }

    @Test
    void lookupAsksTheProvider() throws Exception {
        user.get("/api/instruments/lookup?q=IE00B4L5Y983")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].symbol").value(nullValue()))
                .andExpect(jsonPath("$[0].exchange").value("Xetra"))
                .andExpect(jsonPath("$[0].currency").value("EUR"));
        user.get("/api/instruments/lookup?q=").andExpect(status().isBadRequest());
        user.get("/api/instruments/lookup?q=" + "x".repeat(101)).andExpect(status().isBadRequest());

        prices.down = true;
        user.get("/api/instruments/lookup?q=IE00B4L5Y983")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));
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

        user.post("/api/instruments/" + id + "/refresh", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.price").value(101.2346))
                .andExpect(jsonPath("$.quote.currency").value("USD"))
                .andExpect(jsonPath("$.quote.previousClose").value(100.5))
                .andExpect(jsonPath("$.quote.quotedAt").value("2026-12-09T23:30:00Z"))
                .andExpect(jsonPath("$.quote.fetchedAt").exists())
                .andExpect(jsonPath("$.quote.source").value("fake"));
        user.get("/api/instruments")
                .andExpect(
                        jsonPath("$[?(@.id == %d)].quote.price".formatted(id)).value(hasItem(101.2346)));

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
        user.post("/api/instruments/" + id + "/refresh", "")
                .andExpect(jsonPath("$.quote.price").value(0.876543))
                .andExpect(jsonPath("$.quote.source").value("XTST")); // the venue named by the quote
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id))
                .singleElement()
                .satisfies(p -> assertThat(p.getClose()).isEqualByComparingTo("0.876543"));

        prices.down = true;
        user.post("/api/instruments/" + id + "/refresh", "").andExpect(status().isServiceUnavailable());

        long noSymbol = create(newIsin(), null);
        user.post("/api/instruments/" + noSymbol + "/refresh", "").andExpect(status().isBadRequest());
    }

    @Test
    void pricesFetchedForAReplacedSymbolOrOlderThanTheStoredQuoteAreNotSaved() throws Exception {
        String isin = newIsin();
        long id = create(isin, "OLD.AS");
        Map<Long, String> snapshot = new java.util.HashMap<>();
        store.targets(PriceKey.SYMBOL).forEach((instrumentId, target) -> snapshot.put(instrumentId, target.key()));
        assertThat(snapshot).containsEntry(id, "OLD.AS");

        // The user replaces the symbol while a refresh holds prices fetched for the old one.
        user.put("/api/instruments/" + id, instrument(isin, "NEW.AS")).andExpect(status().isOk());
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
        prices.onLatest = () -> jdbc.update("delete from instrument where id = ?", deleted);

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
        user.put("/api/instruments/" + first, instrument(isinOf(first), "JOB1.DE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote").value(nullValue()));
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

        user.post("/api/instruments/" + id + "/refresh", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.price").value(51.0))
                .andExpect(jsonPath("$.quote.previousClose").value(50.0)) // the last close before the quote's day
                .andExpect(jsonPath("$.quote.source").value("XETR"));

        // The symbol is informational for this provider: changing it keeps the prices.
        user.put("/api/instruments/" + id, instrument(isin, "WHATEVER.DE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.price").value(51.0));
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

        user.post("/api/instruments/" + id + "/refresh", "")
                .andExpect(jsonPath("$.quote.previousClose").value(50.5));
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
        user.post("/api/instruments/" + id + "/refresh", "")
                .andExpect(jsonPath("$.quote.currency").value("USD"))
                .andExpect(jsonPath("$.quote.previousClose").value(nullValue()));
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

        // Retention: 14 days before 2000-01-20 is 2000-01-06.
        assertThat(store.deleteOldIntradayQuotes(Instant.parse("2000-01-20T00:00:00Z")))
                .isGreaterThanOrEqualTo(1);
        assertThat(priceService.intraday(List.of(id), from, to))
                .extracting(p -> p.quotedAt().toString())
                .containsExactly("2000-01-12T10:00:00Z");

        // A new symbol is another listing: its old quotes go, like the latest quote.
        user.put("/api/instruments/" + id, instrument(isin, "NEW.AS")).andExpect(status().isOk());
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

    private String isinOf(long instrumentId) {
        return jdbc.queryForObject("select isin from instrument where id = ?", String.class, instrumentId);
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
