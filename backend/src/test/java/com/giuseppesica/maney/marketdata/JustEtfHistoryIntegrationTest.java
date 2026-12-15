package com.giuseppesica.maney.marketdata;

import static com.giuseppesica.maney.marketdata.MarketDataIntegrationTest.instrument;
import static com.giuseppesica.maney.marketdata.MarketDataIntegrationTest.newIsin;
import static com.giuseppesica.maney.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.MarketDataIntegrationTest.FakeFxRateProvider;
import com.giuseppesica.maney.marketdata.MarketDataIntegrationTest.FakePriceProvider;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.PriceSource;
import com.giuseppesica.maney.marketdata.service.ExposureFetchException;
import com.giuseppesica.maney.marketdata.service.ExposureNoDataException;
import com.giuseppesica.maney.marketdata.service.ExposurePageFetcher;
import com.giuseppesica.maney.marketdata.service.ExposureSource;
import com.giuseppesica.maney.marketdata.service.JustEtfHistoryPriceProvider;
import com.giuseppesica.maney.marketdata.service.JustEtfPriceHistory;
import com.giuseppesica.maney.marketdata.service.MarketDataRefresher;
import com.giuseppesica.maney.marketdata.service.MarketDataService;
import com.giuseppesica.maney.marketdata.service.MarketDataStore;
import com.giuseppesica.maney.marketdata.service.PriceKey;
import com.giuseppesica.maney.marketdata.service.Quote;
import com.giuseppesica.maney.marketdata.service.ReferenceRate;
import com.giuseppesica.maney.marketdata.service.SourceRef;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;

/**
 * justETF's price history end to end against Postgres: market data on, the live provider a fake keyed by ISIN wrapped
 * like in production ({@link JustEtfHistoryPriceProvider} around the real {@link JustEtfPriceHistory}), and justETF
 * itself a fake {@link ExposurePageFetcher} answering invented chart JSON (never the real site).
 */
@SpringBootTest(
        properties = {TestUsers.ALLOW_LIST, "maney.market-data.enabled=true", "maney.market-data.refresh-cron=-"})
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, JustEtfHistoryIntegrationTest.TestBeans.class})
class JustEtfHistoryIntegrationTest {

    private static final ZoneId ROME = ZoneId.of("Europe/Rome");
    // history-from is 2024-01-01 (a Monday): D1-D4 are Tuesday to Friday, D5 the next Monday.
    private static final LocalDate D1 = LocalDate.of(2024, 1, 2);
    private static final LocalDate D2 = LocalDate.of(2024, 1, 3);
    private static final LocalDate D3 = LocalDate.of(2024, 1, 4);
    private static final LocalDate D4 = LocalDate.of(2024, 1, 5);
    private static final LocalDate SATURDAY = LocalDate.of(2024, 1, 6);
    private static final LocalDate SUNDAY = LocalDate.of(2024, 1, 7);
    private static final LocalDate D5 = LocalDate.of(2024, 1, 8);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private FakeJustEtf justEtf;

    @Autowired
    private MarketDataService marketData;

    @Autowired
    private MarketDataStore store;

    @Autowired
    private MarketDataRefresher refresher;

    @Autowired
    private InstrumentPriceDailyRepository dailyPrices;

    @Autowired
    private JdbcTemplate jdbc;

    private Api.User user;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        justEtf.down = false;
        awaitTrue(() -> !refresher.isRefreshing());
    }

    /** Creates an instrument and waits for its first history attempt (the background backfill after creation). */
    private long create(String isin) throws Exception {
        int before = justEtf.calls(isin);
        long id = id(user.post("/api/instruments", instrument(isin, null)).andExpect(status().isCreated()));
        awaitTrue(() -> justEtf.calls(isin) > before);
        return id;
    }

    private void awaitLoaded(long id) {
        awaitTrue(() -> !marketData.instrumentsNeedingHistory().contains(id));
    }

    private Map<LocalDate, InstrumentPriceDaily> stored(long id) {
        return dailyPrices.findByInstrumentIdOrderByPriceDateAsc(id).stream()
                .collect(Collectors.toMap(InstrumentPriceDaily::getPriceDate, Function.identity()));
    }

    private void close(long id, LocalDate date, String close, PriceSource source) {
        jdbc.update(
                "insert into instrument_price_daily (instrument_id, price_date, close, currency, source)"
                        + " values (?, ?, ?, 'EUR', ?)",
                id,
                date,
                new BigDecimal(close),
                source.name());
    }

    @Test
    void aNewInstrumentLoadsItsJustEtfHistoryByItself() throws Exception {
        String isin = newIsin();
        justEtf.series(isin, Map.of(D1, "10", D2, "10.5", SATURDAY, "10.5", SUNDAY, "10.5", D5, "11.25"));

        long id = create(isin);
        awaitLoaded(id);

        Map<LocalDate, InstrumentPriceDaily> closes = stored(id);
        assertThat(closes).containsOnlyKeys(D1, D2, D5);
        assertThat(closes.values()).extracting(InstrumentPriceDaily::getSource).containsOnly(PriceSource.HISTORY);
        assertThat(closes.values())
                .extracting(InstrumentPriceDaily::getCurrency)
                .containsOnly("EUR");
        assertThat(closes.get(D5).getClose()).isEqualByComparingTo("11.25");
    }

    @Test
    void theManualLoadAddsOnlyMissingDaysAndCanRunAgain() throws Exception {
        String isin = newIsin();
        long id = create(isin); // justETF does not know it yet (404): loaded, with nothing stored
        awaitLoaded(id);
        assertThat(stored(id)).isEmpty();
        close(id, D1, "20", PriceSource.PROVIDER);
        close(id, D2, "21", PriceSource.MANUAL);
        justEtf.series(isin, Map.of(D1, "1", D2, "2", D3, "3", D4, "4"));

        user.post("/api/instruments/" + id + "/history", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loaded").value(2))
                .andExpect(jsonPath("$.from").value(D3.toString()))
                .andExpect(jsonPath("$.to").value(D4.toString()));

        Map<LocalDate, InstrumentPriceDaily> closes = stored(id);
        assertThat(closes.get(D1).getClose()).isEqualByComparingTo("20");
        assertThat(closes.get(D1).getSource()).isEqualTo(PriceSource.PROVIDER);
        assertThat(closes.get(D2).getClose()).isEqualByComparingTo("21");
        assertThat(closes.get(D2).getSource()).isEqualTo(PriceSource.MANUAL);
        assertThat(closes.get(D3).getSource()).isEqualTo(PriceSource.HISTORY);
        assertThat(closes.get(D4).getClose()).isEqualByComparingTo("4");

        // Again on an instrument already loaded: nothing new, then only the new day.
        user.post("/api/instruments/" + id + "/history", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loaded").value(0))
                .andExpect(jsonPath("$.from").value(nullValue()))
                .andExpect(jsonPath("$.to").value(nullValue()));
        justEtf.series(isin, Map.of(D1, "1", D2, "2", D3, "3.5", D4, "4", D5, "5"));
        user.post("/api/instruments/" + id + "/history", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loaded").value(1))
                .andExpect(jsonPath("$.from").value(D5.toString()))
                .andExpect(jsonPath("$.to").value(D5.toString()));
        assertThat(stored(id).get(D3).getClose())
                .as("a stored history close is kept")
                .isEqualByComparingTo("3");
    }

    @Test
    void theManualLoadAnswers404ForAnUnknownInstrumentAnd503WhenJustEtfFails() throws Exception {
        user.post("/api/instruments/999999999/history", "").andExpect(status().isNotFound());

        String isin = newIsin();
        long id = create(isin);
        awaitLoaded(id);
        justEtf.down = true;
        user.post("/api/instruments/" + id + "/history", "").andExpect(status().isServiceUnavailable());
    }

    @Test
    void aFailedLoadStaysPendingAndTheScheduledRunRetriesIt() throws Exception {
        justEtf.down = true;
        String isin = newIsin();
        long id = create(isin);
        awaitTrue(() -> !refresher.isRefreshing());
        assertThat(marketData.instrumentsNeedingHistory()).contains(id);

        justEtf.down = false;
        justEtf.series(isin, Map.of(D1, "7", D2, "7.1"));
        marketData.backfillPendingHistory(); // what the scheduled and on-demand refreshes call

        assertThat(marketData.instrumentsNeedingHistory()).doesNotContain(id);
        assertThat(stored(id)).containsOnlyKeys(D1, D2);
    }

    @Test
    void aLiveQuoteAndAManualImportReplaceHistoryCloses() throws Exception {
        String isin = newIsin();
        justEtf.series(isin, Map.of(D1, "10", D2, "11", D3, "12"));
        long id = create(isin);
        awaitLoaded(id);
        assertThat(stored(id)).containsOnlyKeys(D1, D2, D3);

        // The live provider's close of the same day wins (e.g. yesterday's history point, then the day's last quote).
        assertThat(store.saveQuote(
                        id,
                        PriceKey.ISIN,
                        isin,
                        new Quote(isin, new BigDecimal("11.4"), "EUR", null, Instant.parse("2024-01-03T16:00:00Z")),
                        "fake",
                        Instant.now(),
                        ROME))
                .isTrue();
        assertThat(stored(id).get(D2).getClose()).isEqualByComparingTo("11.4");
        assertThat(stored(id).get(D2).getSource()).isEqualTo(PriceSource.PROVIDER);

        // A manual import replaces a history close without overwrite=true.
        user.postCsv("/api/import/prices?dryRun=false", "isin,date,close\n" + isin + ",2024-01-04,12.3\n")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replaced").value(1))
                .andExpect(jsonPath("$.skipped").value(0));
        assertThat(stored(id).get(D3).getClose()).isEqualByComparingTo("12.3");
        assertThat(stored(id).get(D3).getSource()).isEqualTo(PriceSource.MANUAL);
        assertThat(stored(id).get(D1).getSource()).isEqualTo(PriceSource.HISTORY);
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

    /**
     * justETF in memory: chart answers by ISIN (404 for an ISIN it has none for, a failure while {@code down}), and no
     * fund pages at all. Requests the justETF source would refuse fail, as with the real fetcher.
     */
    static class FakeJustEtf extends ExposurePageFetcher {

        private static final Pattern CHART = Pattern.compile("/api/etfs/([A-Z0-9]{12})/performance-chart");

        private final Map<String, String> answers = new ConcurrentHashMap<>();
        private final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
        volatile boolean down;

        FakeJustEtf() {
            super(RestClient.create(), Duration.ZERO);
        }

        void series(String isin, Map<LocalDate, String> closes) {
            answers.put(
                    isin,
                    closes.entrySet().stream()
                            .sorted(Map.Entry.comparingByKey())
                            .map(e -> "{\"date\":\"%s\",\"value\":{\"raw\":%s,\"localized\":\"%s\"}}"
                                    .formatted(e.getKey(), e.getValue(), e.getValue()))
                            .collect(
                                    Collectors.joining(",", "{\"latestQuoteDate\":\"2026-12-15\",\"series\":[", "]}")));
        }

        int calls(String isin) {
            return calls.computeIfAbsent(isin, k -> new AtomicInteger()).get();
        }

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
            return fetchData(source, url, null);
        }

        @Override
        public String fetchData(ExposureSource source, URI url, String cookies) {
            if (!source.isDataUrl(url)) {
                throw new ExposureFetchException("Maney does not read data from " + url.getHost());
            }
            Matcher chart = CHART.matcher(url.getPath());
            if (!chart.matches()) {
                throw new ExposureNoDataException("No fund data in tests (HTTP 404)");
            }
            String isin = chart.group(1);
            calls.computeIfAbsent(isin, k -> new AtomicInteger()).incrementAndGet();
            if (down) {
                throw new ExposureFetchException("The site answered HTTP 500");
            }
            String answer = answers.get(isin);
            if (answer == null) {
                throw new ExposureNoDataException("The site has no such data (HTTP 404)");
            }
            return answer;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestBeans {

        @Bean
        @Primary
        FakeJustEtf fakeJustEtf() {
            return new FakeJustEtf();
        }

        /** An ISIN-keyed live provider with no quotes, wrapped as the configuration wraps Google Finance. */
        @Bean
        @Primary
        JustEtfHistoryPriceProvider testPriceProvider(JustEtfPriceHistory justEtfPriceHistory) {
            FakePriceProvider live = new FakePriceProvider();
            live.key = PriceKey.ISIN;
            return new JustEtfHistoryPriceProvider(live, justEtfPriceHistory);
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
