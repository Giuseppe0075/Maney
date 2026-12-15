package com.giuseppesica.maney.marketdata;

import static com.giuseppesica.maney.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.MarketDataRefreshIntegrationTest.MutableClock;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.service.ExposureFetchException;
import com.giuseppesica.maney.marketdata.service.ExposureNoDataException;
import com.giuseppesica.maney.marketdata.service.ExposurePageFetcher;
import com.giuseppesica.maney.marketdata.service.ExposureSource;
import com.giuseppesica.maney.marketdata.service.ExposureSourceService;
import com.giuseppesica.maney.marketdata.service.FetchedExposure;
import com.giuseppesica.maney.marketdata.service.FetchedExposure.Dimension;
import com.giuseppesica.maney.marketdata.service.InvescoExposureSource;
import com.giuseppesica.maney.marketdata.service.IsharesExposureSource;
import com.giuseppesica.maney.marketdata.service.JustEtfExposureSource;
import com.giuseppesica.maney.marketdata.service.SourceRef;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestInstruments;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
 * Weights read from an issuer's page (docs/exposure-sources.md) against a real Postgres, with a fake source and a fake
 * fetcher instead of the network: the pages' content is programmed per slug. Users can no longer link a page
 * (docs/shared-instruments.md), but instruments linked before keep being read by the background run, so the link is
 * written straight into the table here. Market data stays disabled, so no real source exists and no price refresh runs.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, ExposureSourceIntegrationTest.TestBeans.class})
class ExposureSourceIntegrationTest {

    private static final AtomicInteger NEXT_SLUG = new AtomicInteger();
    private static final LocalDate DEC_10 = LocalDate.of(2026, 12, 10);
    private static final LocalDate DEC_9 = LocalDate.of(2026, 12, 9);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private FakeSource pages;

    @Autowired
    private FakeJustEtfSource justEtf;

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private InstrumentRepository instruments;

    @Autowired
    private ExposureSourceService exposureSources;

    private Api.User user;
    private String isin;
    private long instrument;
    private String slug;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        isin = TestIsins.next();
        instrument = create(isin, AssetClass.EQUITY);
        slug = "fund-" + NEXT_SLUG.incrementAndGet();
    }

    private long create(String isin, AssetClass assetClass) throws Exception {
        Instrument saved = TestInstruments.save(instruments, isin, null);
        saved.setAssetClass(assetClass);
        instruments.save(saved);
        user.addInstrument(isin);
        return saved.getId();
    }

    /** An iShares page linked before users stopped linking pages, never read yet. */
    private void linkLegacy(long id, String slug) {
        jdbc.update(
                "update instrument set exposure_source_issuer = 'ISHARES', exposure_source_product = ?,"
                        + " exposure_source_slug = ?, exposure_fetched_at = null where id = ?",
                "uk/individual/251882",
                slug,
                id);
    }

    private void makeStale(long id) {
        jdbc.update(
                "update instrument set exposure_fetched_at = ? where id = ?",
                Timestamp.from(clock.instant().minus(Duration.ofDays(31))),
                id);
    }

    private String path() {
        return "/api/instruments/" + instrument + "/exposure";
    }

    private static Dimension dimension(LocalDate asOf, String... keysAndWeights) {
        Map<String, BigDecimal> weights = new java.util.LinkedHashMap<>();
        for (int i = 0; i < keysAndWeights.length; i += 2) {
            weights.put(keysAndWeights[i], new BigDecimal(keysAndWeights[i + 1]));
        }
        return new Dimension(asOf, weights, null);
    }

    private FetchedExposure world() {
        return new FetchedExposure(
                isin,
                dimension(DEC_10, "US", "72", "JP", "5.74", "GB", "3.66"),
                dimension(DEC_9, "INFORMATION_TECHNOLOGY", "27.15", "FINANCIALS", "16.4"));
    }

    @Test
    void aLinkedPageIsReadByTheBackgroundRunWithItsSource() throws Exception {
        pages.program(slug, world());
        linkLegacy(instrument, slug);

        assertThat(exposureSources.refreshDue()).isGreaterThanOrEqualTo(1);

        user.get(path())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "JP", "GB")))
                .andExpect(jsonPath("$.sectors", hasSize(2)))
                .andExpect(jsonPath("$.countriesOrigin").value("PAGE"))
                .andExpect(jsonPath("$.source.issuer").value("ISHARES"))
                .andExpect(jsonPath("$.source.asOf").value("2026-12-09"))
                .andExpect(jsonPath("$.source.error").value(nullValue()));
        user.get("/api/instruments")
                .andExpect(jsonPath("$[?(@.id == %d)].exposureSource.issuer".formatted(instrument))
                        .value(contains("ISHARES")));
        assertThat(pages.reads(slug)).isEqualTo(1);
        assertThat(justEtf.reads(isin)).isZero();
    }

    @Test
    void aFailedReadKeepsTheWeightsAndRecordsTheErrorUntilTheNextSuccess() throws Exception {
        pages.program(slug, world());
        linkLegacy(instrument, slug);
        exposureSources.refreshDue();

        pages.program(slug, new ExposureFetchException("The fund page no longer exists (HTTP 404)"));
        makeStale(instrument);
        exposureSources.refreshDue();

        user.get(path())
                .andExpect(jsonPath("$.countries", hasSize(3)))
                .andExpect(jsonPath("$.sectors", hasSize(2)))
                .andExpect(jsonPath("$.source.error").value("The fund page no longer exists (HTTP 404)"));
        user.get("/api/instruments")
                .andExpect(jsonPath("$[?(@.id == %d)].exposureSource.error".formatted(instrument))
                        .value(contains("The fund page no longer exists (HTTP 404)")));

        // A failure is retried after a day.
        pages.program(slug, world());
        clock.advance(Duration.ofHours(25));
        exposureSources.refreshDue();
        user.get(path()).andExpect(jsonPath("$.source.error").value(nullValue()));
    }

    @Test
    void justEtfFillsWhatTheIssuerPageDoesNotPublish() throws Exception {
        pages.program(slug, new FetchedExposure(isin, Dimension.EMPTY, world().sectors()));
        justEtf.program(isin, new FetchedExposure(isin, dimension(DEC_10, "US", "97"), Dimension.EMPTY));
        linkLegacy(instrument, slug);

        exposureSources.refreshDue();

        user.get(path())
                .andExpect(jsonPath("$.countries[*].key").value(contains("US")))
                .andExpect(jsonPath("$.countriesOrigin").value("JUSTETF"))
                .andExpect(jsonPath("$.sectorsOrigin").value("PAGE"))
                .andExpect(jsonPath("$.source.issuer").value("ISHARES"));
    }

    @Test
    void aBondFundsSectorsAreIgnoredAndOnlyItsCountriesRead() throws Exception {
        String bondIsin = TestIsins.next();
        instrument = create(bondIsin, AssetClass.BOND);
        pages.program(
                slug,
                new FetchedExposure(
                        bondIsin,
                        dimension(LocalDate.of(2026, 11, 30), "FR", "26.41", "IT", "22.87", "DE", "18.95"),
                        Dimension.failed("Unknown sector on the Vanguard page: Treasury/Federal (TSY)")));
        linkLegacy(instrument, slug);

        exposureSources.refreshDue();

        user.get(path())
                .andExpect(jsonPath("$.countries[*].key").value(contains("FR", "IT", "DE")))
                .andExpect(jsonPath("$.sectors", empty()))
                .andExpect(jsonPath("$.source.asOf").value("2026-11-30"))
                .andExpect(jsonPath("$.source.error").value(nullValue()));
    }

    @Test
    void anUnlinkedFundIsReadFromJustEtfByIsin() throws Exception {
        justEtf.program(isin, world());

        exposureSources.refreshDue();

        user.get(path())
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "JP", "GB")))
                .andExpect(jsonPath("$.countriesOrigin").value("JUSTETF"))
                .andExpect(jsonPath("$.source").value(nullValue()))
                .andExpect(jsonPath("$.automatic").value(notNullValue()));
    }

    /** iShares' URL rules, with the page content programmed per slug instead of read. */
    static class FakeSource implements ExposureSource {

        private final IsharesExposureSource real = new IsharesExposureSource();
        private final Map<String, Object> answers = new ConcurrentHashMap<>();
        private final Map<String, AtomicInteger> reads = new ConcurrentHashMap<>();

        /** A {@link FetchedExposure} or an {@link ExposureFetchException} to throw. */
        void program(String slug, Object answer) {
            answers.put(slug, answer);
        }

        int reads(String slug) {
            return reads.computeIfAbsent(slug, s -> new AtomicInteger()).get();
        }

        @Override
        public ExposureIssuer issuer() {
            return ExposureIssuer.ISHARES;
        }

        @Override
        public Optional<SourceRef> parse(URI url) {
            return real.parse(url);
        }

        @Override
        public URI url(SourceRef ref) {
            return real.url(ref);
        }

        @Override
        public FetchedExposure read(String page, SourceRef ref) {
            reads.computeIfAbsent(ref.slug(), s -> new AtomicInteger()).incrementAndGet();
            Object answer = answers.get(ref.slug());
            if (answer instanceof ExposureFetchException e) {
                throw new ExposureFetchException(e.getMessage());
            }
            if (answer == null) {
                throw new ExposureFetchException("No page programmed for " + ref.slug());
            }
            return (FetchedExposure) answer;
        }
    }

    /** Invesco's URL and data rules, with two data requests and the answer programmed per slug. */
    static class FakeInvescoSource implements ExposureSource {

        private final InvescoExposureSource real = new InvescoExposureSource();
        private final Map<String, FetchedExposure> answers = new ConcurrentHashMap<>();
        private final AtomicReference<List<String>> lastData = new AtomicReference<>(List.of());

        void program(String slug, FetchedExposure answer) {
            answers.put(slug, answer);
        }

        List<String> lastData() {
            return lastData.get();
        }

        @Override
        public ExposureIssuer issuer() {
            return ExposureIssuer.INVESCO;
        }

        @Override
        public Optional<SourceRef> parse(URI url) {
            return real.parse(url);
        }

        @Override
        public URI url(SourceRef ref) {
            return real.url(ref);
        }

        @Override
        public List<URI> dataUrls(String page, SourceRef ref) {
            String base = "https://dng-api.invesco.com/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7"
                    + "/weightedHoldings/fund?idType=isin&breakdown=";
            return List.of(URI.create(base + "country"), URI.create(base + "sector"));
        }

        @Override
        public boolean isDataUrl(URI url) {
            return real.isDataUrl(url);
        }

        @Override
        public FetchedExposure read(String page, SourceRef ref) {
            throw new ExposureFetchException("Read without its data");
        }

        @Override
        public FetchedExposure read(String page, List<String> data, SourceRef ref) {
            lastData.set(Collections.unmodifiableList(new ArrayList<>(data)));
            FetchedExposure answer = answers.get(ref.slug());
            if (answer == null) {
                throw new ExposureFetchException("No page programmed for " + ref.slug());
            }
            // As the real reader: a failed sector request (null) fails only the sector dimension.
            return data.get(1) == null
                    ? new FetchedExposure(answer.isin(), answer.countries(), Dimension.failed("sector request failed"))
                    : answer;
        }
    }

    /**
     * justETF's URL rules and session, with one "Show more" data request; the answer is programmed per ISIN (an
     * {@link ExposureFetchException} to throw, or none: "not found").
     */
    static class FakeJustEtfSource implements ExposureSource {

        private final JustEtfExposureSource real = new JustEtfExposureSource();
        private final Map<String, Object> answers = new ConcurrentHashMap<>();
        private final Map<String, AtomicInteger> reads = new ConcurrentHashMap<>();

        void program(String isin, Object answer) {
            answers.put(isin, answer);
        }

        int reads(String isin) {
            return reads.computeIfAbsent(isin, s -> new AtomicInteger()).get();
        }

        void resetReads(String isin) {
            reads.remove(isin);
        }

        @Override
        public ExposureIssuer issuer() {
            return ExposureIssuer.JUSTETF;
        }

        @Override
        public Optional<SourceRef> parse(URI url) {
            return real.parse(url);
        }

        @Override
        public URI url(SourceRef ref) {
            return real.url(ref);
        }

        @Override
        public boolean keepsSession() {
            return true;
        }

        @Override
        public List<URI> dataUrls(String page, SourceRef ref) {
            return List.of(URI.create("https://www.justetf.com/en/etf-profile.html"
                    + "?0-1.0-holdingsSection-sectors-loadMoreSectors&isin=" + ref.product() + "&_wicket=1"));
        }

        @Override
        public boolean isDataUrl(URI url) {
            return real.isDataUrl(url);
        }

        @Override
        public FetchedExposure read(String page, SourceRef ref) {
            throw new ExposureFetchException("Read without its data");
        }

        @Override
        public FetchedExposure read(String page, List<String> data, SourceRef ref) {
            reads.computeIfAbsent(ref.product(), s -> new AtomicInteger()).incrementAndGet();
            Object answer = answers.get(ref.product());
            if (answer instanceof ExposureFetchException e) {
                throw new ExposureFetchException(e.getMessage());
            }
            if (answer == null) {
                throw new ExposureNoDataException("The fund page no longer exists (HTTP 404)");
            }
            return (FetchedExposure) answer;
        }
    }

    /** Never calls the network; can hold a fetch until the test releases it. */
    static class FakeFetcher extends ExposurePageFetcher {

        private final Map<String, CountDownLatch> releases = new ConcurrentHashMap<>();
        private final Map<String, CountDownLatch> held = new ConcurrentHashMap<>();

        FakeFetcher() {
            super(RestClient.create(), Duration.ZERO);
        }

        CountDownLatch hold(String slug) {
            held.put(slug, new CountDownLatch(1));
            CountDownLatch release = new CountDownLatch(1);
            releases.put(slug, release);
            return release;
        }

        boolean awaitHeld(String slug) throws InterruptedException {
            return held.get(slug).await(10, TimeUnit.SECONDS);
        }

        @Override
        public String fetch(ExposureSource source, SourceRef ref) {
            source.url(ref); // the URL is still rebuilt from the parts
            CountDownLatch release = releases.remove(ref.slug());
            if (release != null) {
                held.get(ref.slug()).countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return "<html></html>";
        }

        private final AtomicInteger dataRequests = new AtomicInteger();
        private volatile boolean failSectors;
        private final AtomicReference<String> lastCookies = new AtomicReference<>();

        @Override
        public Page fetchPage(ExposureSource source, SourceRef ref) {
            return new Page(fetch(source, ref), source.keepsSession() ? "JSESSIONID=" + ref.product() : null);
        }

        @Override
        public String fetchData(ExposureSource source, URI url, String cookies) {
            lastCookies.set(cookies);
            return fetchData(source, url);
        }

        String lastCookies() {
            return lastCookies.get();
        }

        int dataRequests() {
            return dataRequests.get();
        }

        @Override
        public String fetchData(ExposureSource source, URI url) {
            if (!source.isDataUrl(url)) {
                throw new ExposureFetchException("Not a data URL: " + url);
            }
            dataRequests.incrementAndGet();
            if (failSectors && url.getRawQuery().contains("breakdown=sector")) {
                throw new ExposureFetchException("The site has no such data (HTTP 404)");
            }
            return "data:" + url.getRawQuery().replaceAll(".*breakdown=([a-z]+).*", "$1");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestBeans {

        @Bean
        @Primary
        MutableClock exposureTestClock() {
            return new MutableClock();
        }

        @Bean
        FakeSource fakeExposureSource() {
            return new FakeSource();
        }

        @Bean
        FakeInvescoSource fakeInvescoExposureSource() {
            return new FakeInvescoSource();
        }

        @Bean
        FakeJustEtfSource fakeJustEtfExposureSource() {
            return new FakeJustEtfSource();
        }

        @Bean
        FakeFetcher fakeExposurePageFetcher() {
            return new FakeFetcher();
        }
    }
}
