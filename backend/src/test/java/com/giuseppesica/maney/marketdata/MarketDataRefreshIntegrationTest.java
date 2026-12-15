package com.giuseppesica.maney.marketdata;

import static com.giuseppesica.maney.marketdata.MarketDataIntegrationTest.instrument;
import static com.giuseppesica.maney.marketdata.MarketDataIntegrationTest.newIsin;
import static com.giuseppesica.maney.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.MarketDataIntegrationTest.FakeFxRateProvider;
import com.giuseppesica.maney.marketdata.MarketDataIntegrationTest.FakePriceProvider;
import com.giuseppesica.maney.marketdata.model.FxRateRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.service.DailyClose;
import com.giuseppesica.maney.marketdata.service.ExposureNoDataException;
import com.giuseppesica.maney.marketdata.service.ExposurePageFetcher;
import com.giuseppesica.maney.marketdata.service.ExposureSource;
import com.giuseppesica.maney.marketdata.service.MarketDataRefresher;
import com.giuseppesica.maney.marketdata.service.MarketDataService;
import com.giuseppesica.maney.marketdata.service.MarketDataStore;
import com.giuseppesica.maney.marketdata.service.PriceKey;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.marketdata.service.Quote;
import com.giuseppesica.maney.marketdata.service.ReferenceRate;
import com.giuseppesica.maney.marketdata.service.SourceRef;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;

/**
 * Market data switched on, so the real refresher and listeners run, with fake providers marked {@code @Primary} (the
 * real provider beans exist and are never called) and a clock the test can move forward to make quotes stale. The
 * daily close job is off ({@code -}), so no run at startup or at 22:30 disturbs the counts, and fund pages are
 * "fetched" by an offline fetcher (new equity funds are read from justETF by ISIN).
 */
@SpringBootTest(
        properties = {TestUsers.ALLOW_LIST, "maney.market-data.enabled=true", "maney.market-data.refresh-cron=-"})
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, MarketDataRefreshIntegrationTest.TestBeans.class})
class MarketDataRefreshIntegrationTest {

    private static final ZoneId ROME = ZoneId.of("Europe/Rome");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private FakePriceProvider prices;

    @Autowired
    private MutableClock clock;

    @Autowired
    private MarketDataRefresher refresher;

    @Autowired
    private MarketDataService marketData;

    @Autowired
    private MarketDataStore store;

    @Autowired
    private PriceService priceService;

    @Autowired
    private InstrumentPriceDailyRepository dailyPrices;

    @Autowired
    private FxRateRepository fxRates;

    private Api.User user;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        prices.reset();
        awaitTrue(() -> !refresher.isRefreshing());
    }

    private long create(String symbol) throws Exception {
        return id(user.post("/api/instruments", instrument(newIsin(), symbol)).andExpect(status().isCreated()));
    }

    private Quote quote(String symbol, String price, Instant at) {
        return new Quote(symbol, new BigDecimal(price), "EUR", null, at);
    }

    @Test
    void staleQuotesTriggerExactlyOneBackgroundRefreshAndFreshOnesNone() throws Exception {
        prices.quotes.put("HOLD.AS", quote("HOLD.AS", "50", Instant.parse("2026-12-10T10:00:00Z")));
        long id = create("HOLD.AS");
        // Creating the instrument loads its quote in the background.
        awaitTrue(() -> !priceService.latest(List.of(id)).isEmpty());
        awaitTrue(() -> !marketData.instrumentsNeedingHistory().contains(id));

        int before = prices.latestCalls.get();
        user.get("/api/holdings")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshing").value(false));
        user.get("/api/instruments").andExpect(status().isOk());
        Thread.sleep(200);
        assertThat(prices.latestCalls.get()).as("fresh quotes: no refresh").isEqualTo(before);

        // Two hours later the quotes are stale whether the market is open or closed.
        clock.advance(Duration.ofHours(2));
        prices.quotes.put("HOLD.AS", quote("HOLD.AS", "51", Instant.parse("2026-12-10T11:00:00Z")));
        CountDownLatch gate = new CountDownLatch(1);
        prices.gate = gate;
        user.get("/api/holdings").andExpect(jsonPath("$.refreshing").value(true));
        user.get("/api/holdings").andExpect(jsonPath("$.refreshing").value(true)); // single flight
        user.get("/api/instruments").andExpect(status().isOk());
        gate.countDown();
        awaitTrue(() -> !refresher.isRefreshing());

        assertThat(prices.latestCalls.get() - before).isEqualTo(1);
        assertThat(priceService.latest(List.of(id)).get(id).price()).isEqualByComparingTo("51");
        // The same job loads the missing FX rates.
        assertThat(fxRates.latestDate()).isPresent();
        user.get("/api/holdings").andExpect(jsonPath("$.refreshing").value(false));
        assertThat(prices.latestCalls.get() - before).isEqualTo(1);
    }

    @Test
    void aFailedHistoryBackfillIsRetriedByALaterRefresh() throws Exception {
        prices.historyDown = true;
        prices.quotes.put("RETRY.AS", quote("RETRY.AS", "10", Instant.parse("2026-12-07T10:00:00Z")));
        int attempts = prices.historyCalls.get();
        long id = create("RETRY.AS");
        awaitTrue(() -> prices.historyCalls.get() > attempts
                && !priceService.latest(List.of(id)).isEmpty());

        // Quotes on later days add daily rows, but the history is still pending.
        store.saveQuote(
                id,
                PriceKey.SYMBOL,
                "RETRY.AS",
                quote("RETRY.AS", "11", Instant.parse("2026-12-08T10:00:00Z")),
                "fake",
                clock.instant(),
                ROME);
        store.saveQuote(
                id,
                PriceKey.SYMBOL,
                "RETRY.AS",
                quote("RETRY.AS", "12", Instant.parse("2026-12-09T10:00:00Z")),
                "fake",
                clock.instant(),
                ROME);
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id)).hasSizeGreaterThanOrEqualTo(2);
        assertThat(marketData.instrumentsNeedingHistory()).contains(id);

        prices.historyDown = false;
        prices.history.put(
                "RETRY.AS",
                List.of(
                        new DailyClose(LocalDate.of(2024, 1, 2), new BigDecimal("7"), "EUR"),
                        new DailyClose(LocalDate.of(2024, 1, 3), new BigDecimal("7.1"), "EUR")));
        clock.advance(Duration.ofHours(2)); // quotes stale, and the hourly backfill retry due
        user.get("/api/holdings").andExpect(status().isOk());

        awaitTrue(() -> !marketData.instrumentsNeedingHistory().contains(id));
        assertThat(dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id))
                .extracting(InstrumentPriceDaily::getPriceDate)
                .contains(LocalDate.of(2024, 1, 2), LocalDate.of(2024, 1, 3));
    }

    @Test
    void historyBackfillsRunOneAtATime() throws Exception {
        List<String> symbols = List.of("SER1.DE", "SER2.DE", "SER3.DE");
        for (String symbol : symbols) {
            prices.history.put(symbol, List.of(new DailyClose(LocalDate.of(2024, 1, 2), new BigDecimal("1"), "EUR")));
        }
        List<Long> ids = new java.util.ArrayList<>();
        for (String symbol : symbols) {
            ids.add(create(symbol)); // like an import creating several instruments at once
        }

        awaitTrue(() -> marketData.instrumentsNeedingHistory().stream().noneMatch(ids::contains));
        assertThat(prices.maxHistoryRunning.get()).isEqualTo(1);
    }

    @Test
    void aProviderCatchingUpIsRefreshedAgainAfterTheNormalIntervalEvenWhenTheMarketIsClosed() throws Exception {
        prices.quotes.put("CATCH.DE", quote("CATCH.DE", "5", Instant.parse("2026-12-10T10:00:00Z")));
        long id = create("CATCH.DE");
        awaitTrue(() -> !priceService.latest(List.of(id)).isEmpty());
        clock.advance(Duration.ofHours(2));
        user.get("/api/holdings").andExpect(status().isOk());
        awaitTrue(() -> !refresher.isRefreshing());

        // Two minutes later: due only because the provider has work left (outside market hours it would wait an hour).
        prices.catchingUp = true;
        int before = prices.latestCalls.get();
        clock.advance(Duration.ofMinutes(2));
        user.get("/api/holdings").andExpect(status().isOk());
        awaitTrue(() -> !refresher.isRefreshing());

        assertThat(prices.latestCalls.get() - before).isEqualTo(1);
    }

    @Test
    void instrumentsCreatedTogetherShareOneQuoteRefresh() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        prices.gate = gate;
        int before = prices.latestCalls.get();
        create("BATCH1.DE");
        awaitTrue(() -> prices.latestCalls.get() == before + 1); // its refresh runs, held by the gate

        for (String symbol : List.of("BATCH2.DE", "BATCH3.DE", "BATCH4.DE")) {
            create(symbol); // like an import: these queue a single refresh of all quotes
        }
        prices.gate = null;
        gate.countDown();
        awaitTrue(() -> marketData.instrumentsNeedingHistory().isEmpty());
        Thread.sleep(200);

        assertThat(prices.latestCalls.get() - before).isEqualTo(2);
    }

    private static void awaitTrue(BooleanSupplier condition) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (!condition.getAsBoolean()) {
            assertThat(Instant.now()).as("condition not met in time").isBefore(deadline);
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    /** The system clock plus an offset the test can move forward. */
    static class MutableClock extends Clock {

        private volatile Duration offset = Duration.ZERO;

        void advance(Duration duration) {
            offset = offset.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.offset(Clock.system(zone), offset);
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(offset);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestBeans {

        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock();
        }

        @Bean
        @Primary
        FakePriceProvider primaryFakePriceProvider() {
            return new FakePriceProvider();
        }

        /** Never calls the network: every fund page is "not found". */
        @Bean
        @Primary
        ExposurePageFetcher offlineExposurePageFetcher() {
            return new ExposurePageFetcher(RestClient.create(), Duration.ZERO) {
                @Override
                public String fetch(ExposureSource source, SourceRef ref) {
                    throw new ExposureNoDataException("No fund pages in tests (HTTP 404)");
                }

                @Override
                public Page fetchPage(ExposureSource source, SourceRef ref) {
                    throw new ExposureNoDataException("No fund pages in tests (HTTP 404)");
                }

                @Override
                public String fetchData(ExposureSource source, URI url) {
                    throw new ExposureNoDataException("No fund pages in tests (HTTP 404)");
                }

                @Override
                public String fetchData(ExposureSource source, URI url, String cookies) {
                    throw new ExposureNoDataException("No fund pages in tests (HTTP 404)");
                }
            };
        }

        @Bean
        @Primary
        FakeFxRateProvider primaryFakeFxRateProvider() {
            FakeFxRateProvider fx = new FakeFxRateProvider();
            fx.rates.add(new ReferenceRate(LocalDate.of(2025, 6, 2), "USD", new BigDecimal("1.1")));
            return fx;
        }
    }
}
