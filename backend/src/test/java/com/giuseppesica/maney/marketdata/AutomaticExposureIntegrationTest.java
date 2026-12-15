package com.giuseppesica.maney.marketdata;

import static com.giuseppesica.maney.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.ExposureSourceIntegrationTest.FakeJustEtfSource;
import com.giuseppesica.maney.marketdata.MarketDataRefreshIntegrationTest.MutableClock;
import com.giuseppesica.maney.marketdata.service.ExposureFetchException;
import com.giuseppesica.maney.marketdata.service.ExposureSourceService;
import com.giuseppesica.maney.marketdata.service.FetchedExposure;
import com.giuseppesica.maney.marketdata.service.FetchedExposure.Dimension;
import com.giuseppesica.maney.marketdata.service.MarketDataRefresher;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import com.jayway.jsonpath.PathNotFoundException;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Unlinked equity and bond funds read from justETF by ISIN (docs/exposure-sources.md, "Automatic justETF by ISIN")
 * against a real Postgres, with the fake justETF source and fetcher of {@link ExposureSourceIntegrationTest} (same
 * Spring context): justETF's answer is programmed per ISIN, and an unprogrammed ISIN is "not found" (HTTP 404).
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, ExposureSourceIntegrationTest.TestBeans.class})
class AutomaticExposureIntegrationTest {

    private static final LocalDate DEC_10 = LocalDate.of(2026, 12, 10);
    private static final LocalDate DEC_9 = LocalDate.of(2026, 12, 9);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private FakeJustEtfSource justEtf;

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MarketDataRefresher refresher;

    @Autowired
    private ExposureSourceService exposureSources;

    private Api.User user;
    private String isin;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        isin = TestIsins.next();
    }

    private long create(String isin, String assetClass) throws Exception {
        return id(user.post("/api/instruments", """
                        {"isin":"%s","name":"Some fund","currency":"EUR","assetClass":"%s"}""".formatted(isin, assetClass)).andExpect(status().isCreated()));
    }

    private static String path(long id) {
        return "/api/instruments/" + id + "/exposure";
    }

    private ResultActions refresh(long id) throws Exception {
        return user.post(path(id) + "-source/refresh", "");
    }

    private static Dimension dimension(LocalDate asOf, String... keysAndWeights) {
        Map<String, BigDecimal> weights = new LinkedHashMap<>();
        for (int i = 0; i < keysAndWeights.length; i += 2) {
            weights.put(keysAndWeights[i], new BigDecimal(keysAndWeights[i + 1]));
        }
        return new Dimension(asOf, weights, null);
    }

    private FetchedExposure profile(String isin) {
        return new FetchedExposure(
                isin,
                dimension(DEC_10, "US", "97.33", "IE", "1.21"),
                dimension(DEC_9, "INFORMATION_TECHNOLOGY", "44", "FINANCIALS", "12"));
    }

    private Timestamp fetchedAt(long id) {
        return jdbc.queryForObject("select exposure_fetched_at from instrument where id = ?", Timestamp.class, id);
    }

    private void makeStale(long id) {
        jdbc.update(
                "update instrument set exposure_fetched_at = ? where id = ?",
                Timestamp.from(clock.instant().minus(Duration.ofDays(31))),
                id);
    }

    /** Waits for every job queued so far on the market-data worker. */
    private void drainWorker() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        refresher.execute(done::countDown);
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
    }

    private void awaitJsonValue(long id, String jsonPath, Object expected) {
        awaitTrue(() -> {
            try {
                return expected.equals(Api.read(user.get(path(id)), jsonPath));
            } catch (PathNotFoundException e) {
                return false; // e.g. a list still empty until the background read lands
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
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

    @Test
    void aNewUnlinkedEquityFundGetsItsListsFromJustEtf() throws Exception {
        justEtf.program(isin, profile(isin));

        long id = create(isin, "EQUITY");

        awaitJsonValue(id, "$.countriesOrigin", "JUSTETF");
        user.get(path(id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedAt").value(notNullValue()))
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "IE")))
                .andExpect(jsonPath("$.countries[0].weight").value(97.33))
                .andExpect(jsonPath("$.sectors[*].key").value(contains("INFORMATION_TECHNOLOGY", "FINANCIALS")))
                .andExpect(jsonPath("$.sectorsOrigin").value("JUSTETF"))
                .andExpect(jsonPath("$.source").value(nullValue()))
                .andExpect(jsonPath("$.justEtfUrl").value("https://www.justetf.com/en/etf-profile.html?isin=" + isin))
                .andExpect(jsonPath("$.automatic.asOf").value("2026-12-09")) // the older of the two dates
                .andExpect(jsonPath("$.automatic.fetchedAt").value(notNullValue()))
                .andExpect(jsonPath("$.automatic.error").value(nullValue()));
        assertThat(justEtf.reads(isin)).isEqualTo(1);
        // Still no link on the instrument list.
        user.get("/api/instruments")
                .andExpect(jsonPath("$[?(@.id == %d)].exposureSource".formatted(id))
                        .value(contains(nullValue())));
    }

    @Test
    void aBondFundGetsOnlyItsCountries() throws Exception {
        justEtf.program(isin, profile(isin));

        long id = create(isin, "BOND");

        awaitJsonValue(id, "$.countriesOrigin", "JUSTETF");
        user.get(path(id))
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "IE")))
                .andExpect(jsonPath("$.sectors", empty()))
                .andExpect(jsonPath("$.sectorsOrigin").value(nullValue()))
                .andExpect(jsonPath("$.automatic.asOf").value("2026-12-10"))
                .andExpect(jsonPath("$.automatic.error").value(nullValue()));
    }

    @Test
    void aFundJustEtfDoesNotCoverRecordsTheAttemptButNoError() throws Exception {
        long id = create(isin, "EQUITY"); // nothing programmed: justETF answers 404

        awaitTrue(() -> fetchedAt(id) != null);
        user.get(path(id))
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.countriesOrigin").value(nullValue()))
                // The profile link is there even before justETF gave anything.
                .andExpect(jsonPath("$.justEtfUrl").value("https://www.justetf.com/en/etf-profile.html?isin=" + isin))
                .andExpect(jsonPath("$.automatic.fetchedAt").value(notNullValue()))
                .andExpect(jsonPath("$.automatic.error").value(nullValue()));
        assertThat(jdbc.queryForObject(
                        "select count(*) from instrument where id = ? and exposure_fetch_error is null",
                        Integer.class,
                        id))
                .isEqualTo(1);

        // Not a failure, so not read again after a day: only after 30.
        clock.advance(Duration.ofDays(2));
        user.get("/api/instruments").andExpect(status().isOk());
        drainWorker();
        assertThat(justEtf.reads(isin)).isEqualTo(1);

        // "Refresh now" too: 200, nothing changes.
        refresh(id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.automatic.error").value(nullValue()));
        assertThat(justEtf.reads(isin)).isEqualTo(2);
    }

    @Test
    void aTypedListIsNeverTouched() throws Exception {
        long id = create(isin, "EQUITY");
        awaitTrue(() -> fetchedAt(id) != null);
        user.put(path(id), """
                        {"countries":[{"key":"US","weight":50}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countriesOrigin").value("TYPED"))
                .andExpect(jsonPath("$.automatic").value(notNullValue()));
        justEtf.program(isin, profile(isin));
        makeStale(id);

        user.get("/api/reports/exposure").andExpect(status().isOk());

        awaitJsonValue(id, "$.sectorsOrigin", "JUSTETF");
        user.get(path(id))
                .andExpect(jsonPath("$.countries[*].key").value(contains("US")))
                .andExpect(jsonPath("$.countries[0].weight").value(50.0))
                .andExpect(jsonPath("$.countriesOrigin").value("TYPED"))
                .andExpect(jsonPath("$.sectors[*].key").value(contains("INFORMATION_TECHNOLOGY", "FINANCIALS")));

        // Once every used list is typed, justETF is not asked any more.
        user.put(path(id), """
                        {"sectors":[{"key":"ENERGY","weight":5}]}""").andExpect(status().isOk());
        int reads = justEtf.reads(isin);
        makeStale(id);
        user.get("/api/instruments").andExpect(status().isOk());
        drainWorker();
        assertThat(justEtf.reads(isin)).isEqualTo(reads);
    }

    @Test
    void aCommodityIsNeverReadFromJustEtf() throws Exception {
        justEtf.program(isin, profile(isin));

        long id = create(isin, "COMMODITY");
        user.get("/api/instruments").andExpect(status().isOk());
        user.get("/api/reports/exposure").andExpect(status().isOk());
        exposureSources.refreshDue();
        drainWorker();

        assertThat(justEtf.reads(isin)).isZero();
        assertThat(fetchedAt(id)).isNull();
        user.get(path(id))
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.automatic").value(nullValue()))
                .andExpect(jsonPath("$.justEtfUrl").value(nullValue()));
        refresh(id).andExpect(status().isConflict());
        assertThat(justEtf.reads(isin)).isZero();
    }

    @Test
    void clearingAListGivesItBackToJustEtf() throws Exception {
        justEtf.program(isin, profile(isin));
        long id = create(isin, "EQUITY");
        awaitJsonValue(id, "$.countriesOrigin", "JUSTETF");

        justEtf.program(
                isin, new FetchedExposure(isin, dimension(DEC_10, "DE", "40"), dimension(DEC_10, "ENERGY", "30")));
        user.put(path(id), """
                        {"countries":[]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.countriesOrigin").value(nullValue()))
                .andExpect(jsonPath("$.sectorsOrigin").value("JUSTETF"));
        assertThat(fetchedAt(id)).isNull();

        user.get("/api/instruments").andExpect(status().isOk());

        awaitJsonValue(id, "$.countries[0].key", "DE");
        user.get(path(id))
                .andExpect(jsonPath("$.countriesOrigin").value("JUSTETF"))
                .andExpect(jsonPath("$.sectors[*].key").value(contains("ENERGY")));
    }

    @Test
    void refreshNowReadsJustEtfForAnUnlinkedFundAndRecordsFailures() throws Exception {
        long id = create(isin, "EQUITY");
        awaitTrue(() -> fetchedAt(id) != null);

        justEtf.program(isin, profile(isin));
        refresh(id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "IE")))
                .andExpect(jsonPath("$.countriesOrigin").value("JUSTETF"))
                .andExpect(jsonPath("$.sectorsOrigin").value("JUSTETF"))
                .andExpect(jsonPath("$.automatic.error").value(nullValue()));
        refresh(id).andExpect(status().isTooManyRequests());

        // justETF failing: 503, the error is recorded and what it gave before stays.
        clock.advance(Duration.ofMinutes(2));
        justEtf.program(isin, new ExposureFetchException("The site is busy, try again later (HTTP 503)"));
        refresh(id)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EXPOSURE_FETCH"));
        user.get(path(id))
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "IE")))
                .andExpect(jsonPath("$.countriesOrigin").value("JUSTETF"))
                .andExpect(jsonPath("$.automatic.error").value("The site is busy, try again later (HTTP 503)"));
        int reads = justEtf.reads(isin);

        // A failure is read again by the background run after a day, not before; the success clears the error.
        justEtf.program(isin, new FetchedExposure(isin, dimension(DEC_10, "DE", "40"), Dimension.EMPTY));
        clock.advance(Duration.ofHours(23));
        user.get("/api/instruments").andExpect(status().isOk());
        drainWorker();
        assertThat(justEtf.reads(isin)).isEqualTo(reads);

        clock.advance(Duration.ofHours(2));
        user.get("/api/instruments").andExpect(status().isOk());
        awaitJsonValue(id, "$.countries[0].key", "DE");
        user.get(path(id))
                .andExpect(jsonPath("$.automatic.error").value(nullValue()))
                // justETF has no sectors now: the ones it gave before stay.
                .andExpect(jsonPath("$.sectors[*].key").value(contains("INFORMATION_TECHNOLOGY", "FINANCIALS")));
    }

    @Test
    void theScheduledRunReadsTheFundsThatAreDue() throws Exception {
        long id = create(isin, "EQUITY");
        awaitTrue(() -> fetchedAt(id) != null);
        justEtf.program(isin, profile(isin));
        makeStale(id);

        assertThat(exposureSources.refreshDue()).isGreaterThanOrEqualTo(1);

        user.get(path(id))
                .andExpect(jsonPath("$.countriesOrigin").value("JUSTETF"))
                .andExpect(jsonPath("$.sectors.length()").value(greaterThanOrEqualTo(1)));
    }
}
