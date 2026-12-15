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
import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import com.giuseppesica.maney.marketdata.service.ExposureFetchException;
import com.giuseppesica.maney.marketdata.service.ExposureNoDataException;
import com.giuseppesica.maney.marketdata.service.ExposurePageFetcher;
import com.giuseppesica.maney.marketdata.service.ExposureSource;
import com.giuseppesica.maney.marketdata.service.FetchedExposure;
import com.giuseppesica.maney.marketdata.service.FetchedExposure.Dimension;
import com.giuseppesica.maney.marketdata.service.InvescoExposureSource;
import com.giuseppesica.maney.marketdata.service.IsharesExposureSource;
import com.giuseppesica.maney.marketdata.service.JustEtfExposureSource;
import com.giuseppesica.maney.marketdata.service.SourceRef;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.client.RestClient;

/**
 * Weights read from the issuer's page (docs/exposure-sources.md) against a real Postgres, with a fake source and a
 * fake fetcher instead of the network: the pages' content is programmed per slug. Market data stays disabled, so no
 * real source exists and no price refresh runs; the stale refresh still uses the market-data worker.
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
    private FakeFetcher fetcher;

    @Autowired
    private FakeInvescoSource invesco;

    @Autowired
    private FakeJustEtfSource justEtf;

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcTemplate jdbc;

    private Api.User user;
    private String isin;
    private long instrument;
    private String slug;
    // When the read of justETF by ISIN after creation (no profile programmed: not covered) was recorded.
    private Timestamp createdFetchedAt;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        isin = TestIsins.next();
        instrument = create(isin, "EQUITY");
        slug = "fund-" + NEXT_SLUG.incrementAndGet();
        // A new equity fund is read from justETF by ISIN in the background: wait for it, then count from zero.
        awaitTrue(() -> fetchedAt(instrument) != null);
        createdFetchedAt = fetchedAt(instrument);
        justEtf.resetReads(isin);
    }

    private Timestamp fetchedAt(long id) {
        return jdbc.queryForObject("select exposure_fetched_at from instrument where id = ?", Timestamp.class, id);
    }

    private long create(String isin, String assetClass) throws Exception {
        return id(user.post("/api/instruments", """
                        {"isin":"%s","name":"World ETF","currency":"EUR","assetClass":"%s"}""".formatted(isin, assetClass)).andExpect(status().isCreated()));
    }

    private static String url(String slug) {
        return "https://www.ishares.com/uk/individual/en/products/251882/" + slug;
    }

    private String path() {
        return "/api/instruments/" + instrument + "/exposure";
    }

    private ResultActions link(String url) throws Exception {
        return user.put(path() + "-source", """
                {"url":"%s"}""".formatted(url));
    }

    private ResultActions refresh() throws Exception {
        return user.post(path() + "-source/refresh", "");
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
    void linkingReadsThePageAndSavesTheWeightsWithTheSource() throws Exception {
        pages.program(slug, world());

        link(url(slug) + "?switchLocale=y#tab")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instrumentId").value(instrument))
                .andExpect(jsonPath("$.updatedAt").value(notNullValue()))
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "JP", "GB")))
                .andExpect(jsonPath("$.countries[0].weight").value(72.0))
                .andExpect(jsonPath("$.sectors[*].key").value(contains("INFORMATION_TECHNOLOGY", "FINANCIALS")))
                .andExpect(jsonPath("$.source.url").value(url(slug)))
                .andExpect(jsonPath("$.source.issuer").value("ISHARES"))
                .andExpect(jsonPath("$.source.asOf").value("2026-12-09")) // the older of the two dates
                .andExpect(jsonPath("$.source.fetchedAt").value(notNullValue()))
                .andExpect(jsonPath("$.source.error").value(nullValue()));

        // Global like the instrument.
        new Api(mvc)
                .newUser()
                .get(path())
                .andExpect(jsonPath("$.countries", hasSize(3)))
                .andExpect(jsonPath("$.source.issuer").value("ISHARES"));
        user.get("/api/instruments")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == %d)].exposureSource.issuer".formatted(instrument))
                        .value(contains("ISHARES")))
                .andExpect(jsonPath("$[?(@.id == %d)].exposureSource.error".formatted(instrument))
                        .value(contains(nullValue())));
    }

    @Test
    void anInvescoPageIsLinkedAndItsDataRequestsGoThroughTheFetcher() throws Exception {
        invesco.program(slug, world());
        String page = "https://www.invesco.com/uk/en/financial-products/etfs/" + slug + ".html";
        int dataBefore = fetcher.dataRequests();

        link(page + "?x=1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "JP", "GB")))
                .andExpect(jsonPath("$.source.issuer").value("INVESCO"))
                .andExpect(jsonPath("$.source.url").value(page))
                .andExpect(jsonPath("$.source.error").value(nullValue()));

        // The page, then its two data requests, each answer handed to the source in order.
        assertThat(fetcher.dataRequests() - dataBefore).isEqualTo(2);
        assertThat(invesco.lastData()).containsExactly("data:country", "data:sector");
        assertThat(jdbc.queryForObject(
                        "select exposure_source_issuer || '/' || exposure_source_product from instrument where id = ?",
                        String.class,
                        instrument))
                .isEqualTo("INVESCO/uk");
    }

    @Test
    void aFailedSectorRequestStillLinksABondFundsCountries() throws Exception {
        instrument = create(isin = TestIsins.next(), "BOND");
        invesco.program(slug, world());
        fetcher.failSectors = true;
        try {
            link("https://www.invesco.com/uk/en/financial-products/etfs/" + slug + ".html")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.countries[*].key").value(contains("US", "JP", "GB")))
                    .andExpect(jsonPath("$.source.error").value(nullValue()));
        } finally {
            fetcher.failSectors = false;
        }
        assertThat(invesco.lastData()).containsExactly("data:country", null);
    }

    @Test
    void anotherFundsPageIsRefusedAndNothingIsSaved() throws Exception {
        pages.program(slug, new FetchedExposure("IE00BKM4GZ66", world().countries(), world().sectors()));

        link(url(slug))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_ISIN_MISMATCH"))
                .andExpect(jsonPath("$.pageIsin").value("IE00BKM4GZ66"));

        assertNothingSaved();
    }

    @Test
    void aFailedLinkPersistsNothingAndAnswersWithTheCode() throws Exception {
        pages.program(slug, new ExposureFetchException("The site blocked the request (HTTP 403)"));
        link(url(slug))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EXPOSURE_FETCH"))
                .andExpect(jsonPath("$.detail").value("The site blocked the request (HTTP 403)"));
        assertNothingSaved();

        // A label the page has that Maney cannot map fails the link too, naming it.
        pages.program(
                slug,
                new FetchedExposure(
                        isin,
                        Dimension.failed("Unknown country on the iShares page: Atlantis (ZZ)"),
                        world().sectors()));
        link(url(slug))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EXPOSURE_FETCH"))
                .andExpect(jsonPath("$.detail").value("Unknown country on the iShares page: Atlantis (ZZ)"));
        assertNothingSaved();

        // Weights that do not pass the validation of typed ones become a fetch error, not EXPOSURE_KEY.
        pages.program(slug, new FetchedExposure(isin, dimension(DEC_10, "XX", "10"), Dimension.EMPTY));
        link(url(slug))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EXPOSURE_FETCH"));
        assertNothingSaved();

        link("https://www.ishares.com/it/investitori-privati/it/prodotti/251882/" + slug)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_SOURCE_URL"));
        link("https://www.ishares.com.evil.test/uk/individual/en/products/251882/" + slug)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_SOURCE_URL"));
        link("").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION"));
        user.put("/api/instruments/999999999/exposure-source", """
                {"url":"%s"}""".formatted(url(slug)))
                .andExpect(status().isNotFound());
        assertNothingSaved();
    }

    @Test
    void refreshReadsThePageAgainWithAOneMinuteCooldown() throws Exception {
        pages.program(slug, world());
        link(url(slug)).andExpect(status().isOk());
        pages.program(slug, new FetchedExposure(isin, dimension(DEC_10, "US", "70", "JP", "6"), world().sectors()));

        refresh()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "JP")))
                .andExpect(jsonPath("$.countries[0].weight").value(70.0))
                .andExpect(jsonPath("$.source.error").value(nullValue()));
        int reads = pages.reads(slug);

        refresh().andExpect(status().isTooManyRequests());
        assertThat(pages.reads(slug)).as("no request within the cooldown").isEqualTo(reads);

        clock.advance(Duration.ofSeconds(61));
        refresh().andExpect(status().isOk());
        assertThat(pages.reads(slug)).isEqualTo(reads + 1);
    }

    @Test
    void aFailedRefreshKeepsTheWeightsAndRecordsTheErrorUntilTheNextSuccess() throws Exception {
        pages.program(slug, world());
        link(url(slug)).andExpect(status().isOk());
        String linkedAt = Api.read(user.get(path()), "$.source.fetchedAt");
        clock.advance(Duration.ofSeconds(1));

        pages.program(slug, new ExposureFetchException("The fund page no longer exists (HTTP 404)"));
        refresh()
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EXPOSURE_FETCH"))
                .andExpect(jsonPath("$.detail").value("The fund page no longer exists (HTTP 404)"));

        // Committed although the request failed: the weights stay, the error and the attempt are recorded.
        user.get(path())
                .andExpect(jsonPath("$.countries", hasSize(3)))
                .andExpect(jsonPath("$.sectors", hasSize(2)))
                .andExpect(jsonPath("$.source.error").value("The fund page no longer exists (HTTP 404)"))
                .andExpect(jsonPath("$.source.asOf").value("2026-12-09"));
        assertThat((String) Api.read(user.get(path()), "$.source.fetchedAt")).isNotEqualTo(linkedAt);
        user.get("/api/instruments")
                .andExpect(jsonPath("$[?(@.id == %d)].exposureSource.error".formatted(instrument))
                        .value(contains("The fund page no longer exists (HTTP 404)")));

        // An ISIN that changed on the page is a failure of the refresh, not a 400.
        clock.advance(Duration.ofSeconds(61));
        pages.program(slug, new FetchedExposure("IE00BKM4GZ66", world().countries(), world().sectors()));
        refresh()
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("The page is about ISIN IE00BKM4GZ66, not " + isin));

        clock.advance(Duration.ofSeconds(61));
        pages.program(slug, world());
        refresh()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.error").value(nullValue()));
    }

    @Test
    void aDimensionThatComesBackEmptyFailsTheRefresh() throws Exception {
        pages.program(slug, world());
        link(url(slug)).andExpect(status().isOk());

        // Even with justETF ready to fill them: the page's own list stays its own, and its break shows.
        justEtf.program(isin, new FetchedExposure(isin, Dimension.EMPTY, dimension(DEC_9, "ENERGY", "10")));
        pages.program(slug, new FetchedExposure(isin, world().countries(), Dimension.EMPTY));
        refresh()
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EXPOSURE_FETCH"))
                .andExpect(jsonPath("$.detail").value("The page no longer has sector weights"));
        user.get(path())
                .andExpect(jsonPath("$.sectors", hasSize(2)))
                .andExpect(jsonPath("$.sectorsOrigin").value("PAGE"))
                .andExpect(jsonPath("$.source.error").value("The page no longer has sector weights"));
        assertThat(justEtf.reads(isin)).isZero();
    }

    @Test
    void aGapJustEtfCouldNotFillIsNotedAndReadAgainAfterADay() throws Exception {
        pages.program(slug, new FetchedExposure(isin, Dimension.EMPTY, world().sectors()));
        justEtf.program(isin, new ExposureFetchException("The site is busy, try again later (HTTP 503)"));

        link(url(slug))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.sectorsOrigin").value("PAGE"))
                .andExpect(jsonPath("$.source.error")
                        .value("justETF could not fill the countries (The site is busy, try again later (HTTP 503))"));

        // Not yet a day: the background run leaves it alone.
        justEtf.program(isin, new FetchedExposure(isin, dimension(DEC_10, "US", "97"), Dimension.EMPTY));
        clock.advance(Duration.ofHours(23));
        user.get("/api/instruments").andExpect(status().isOk());
        assertThat(justEtf.reads(isin)).isEqualTo(1);

        clock.advance(Duration.ofHours(2));
        user.get("/api/instruments").andExpect(status().isOk());
        awaitTrue(() -> justEtf.reads(isin) == 2);
        awaitTrue(() -> {
            try {
                return "JUSTETF".equals(Api.read(user.get(path()), "$.countriesOrigin"));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        user.get(path()).andExpect(jsonPath("$.source.error").value(nullValue()));
    }

    @Test
    void linkingKeepsTypedWeightsOnlyWhereThePageHasNone() throws Exception {
        user.put(path(), """
                {"countries":[{"key":"US","weight":50},{"key":"JP","weight":10}],"sectors":[{"key":"ENERGY","weight":3}]}""").andExpect(status().isOk());
        pages.program(slug, new FetchedExposure(isin, Dimension.EMPTY, world().sectors()));

        link(url(slug))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "JP")))
                .andExpect(jsonPath("$.countriesOrigin").value("TYPED"))
                .andExpect(jsonPath("$.sectors[*].key").value(contains("INFORMATION_TECHNOLOGY", "FINANCIALS")))
                .andExpect(jsonPath("$.sectorsOrigin").value("PAGE"))
                .andExpect(jsonPath("$.source.asOf").value("2026-12-09"));
        // Typed countries: justETF is not asked.
        assertThat(justEtf.reads(isin)).isZero();

        // Another page that publishes countries replaces them; the sectors it lacks, justETF cannot fill here.
        String other = slug + "-other";
        pages.program(other, new FetchedExposure(isin, world().countries(), Dimension.EMPTY));
        link(url(other))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", hasSize(3)))
                .andExpect(jsonPath("$.countriesOrigin").value("PAGE"))
                .andExpect(jsonPath("$.sectors", empty()))
                .andExpect(jsonPath("$.sectorsOrigin").value(nullValue()))
                .andExpect(jsonPath("$.source.url").value(url(other)));
        assertThat(justEtf.reads(isin)).isEqualTo(1);
    }

    @Test
    void justEtfFillsWhatTheIssuerPageDoesNotPublishAndKeepsItWhenItCannotBeRead() throws Exception {
        pages.program(slug, new FetchedExposure(isin, Dimension.EMPTY, world().sectors()));
        justEtf.program(
                isin,
                new FetchedExposure(
                        isin,
                        dimension(LocalDate.of(2026, 10, 30), "US", "97.33", "IE", "1.21"),
                        dimension(DEC_9, "INFORMATION_TECHNOLOGY", "44")));

        link(url(slug))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "IE")))
                .andExpect(jsonPath("$.countriesOrigin").value("JUSTETF"))
                // The issuer's sectors win over justETF's.
                .andExpect(jsonPath("$.sectors[*].key").value(contains("INFORMATION_TECHNOLOGY", "FINANCIALS")))
                .andExpect(jsonPath("$.sectors[0].weight").value(27.15))
                .andExpect(jsonPath("$.sectorsOrigin").value("PAGE"))
                .andExpect(jsonPath("$.source.issuer").value("ISHARES"))
                .andExpect(jsonPath("$.source.asOf").value("2026-10-30"))
                .andExpect(jsonPath("$.justEtfUrl").value("https://www.justetf.com/en/etf-profile.html?isin=" + isin));
        // The "Show more" request carried the session of justETF's page.
        assertThat(fetcher.lastCookies()).isEqualTo("JSESSIONID=" + isin);

        // justETF down: the refresh still succeeds and its countries stay.
        clock.advance(Duration.ofMinutes(2));
        justEtf.program(isin, new ExposureFetchException("justETF answered HTTP 503"));
        refresh()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", hasSize(2)))
                .andExpect(jsonPath("$.countriesOrigin").value("JUSTETF"))
                .andExpect(jsonPath("$.source.error").value(nullValue()));

        // Once the issuer publishes countries, its own win.
        clock.advance(Duration.ofMinutes(2));
        pages.program(slug, world());
        refresh()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", hasSize(3)))
                .andExpect(jsonPath("$.countriesOrigin").value("PAGE"))
                .andExpect(jsonPath("$.justEtfUrl").value(nullValue()));
        assertThat(justEtf.reads(isin)).isEqualTo(2);
    }

    @Test
    void aDimensionThePageLacksCanBeTypedWhileLinkedAndGivenBackToJustEtf() throws Exception {
        pages.program(slug, new FetchedExposure(isin, Dimension.EMPTY, world().sectors()));
        link(url(slug))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.countriesOrigin").value(nullValue()));

        // The page's sectors cannot be typed over, not even with the countries.
        user.put(path(), """
                        {"countries":[{"key":"US","weight":60}],"sectors":[{"key":"ENERGY","weight":5}]}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXPOSURE_LINKED"));
        user.put(path(), """
                        {"countries":[{"key":"US","weight":60}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[0].key").value("US"))
                .andExpect(jsonPath("$.countriesOrigin").value("TYPED"))
                .andExpect(jsonPath("$.sectors", hasSize(2)))
                .andExpect(jsonPath("$.source.issuer").value("ISHARES"));

        // Refreshing keeps them, and justETF (asked once when linking) is not asked again.
        assertThat(justEtf.reads(isin)).isEqualTo(1);
        justEtf.program(isin, new FetchedExposure(isin, dimension(DEC_10, "US", "90"), Dimension.EMPTY));
        refresh()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[0].weight").value(60.0));
        assertThat(justEtf.reads(isin)).isEqualTo(1);

        // Cleared: back to automatic, read again by the next background run.
        user.put(path(), """
                        {"countries":[]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.countriesOrigin").value(nullValue()));
        assertThat(jdbc.queryForObject(
                        "select count(*) from instrument where id = ? and exposure_fetched_at is null",
                        Integer.class,
                        instrument))
                .isEqualTo(1);
        user.get("/api/instruments").andExpect(status().isOk());
        awaitTrue(() -> {
            try {
                return "JUSTETF".equals(Api.read(user.get(path()), "$.countriesOrigin"));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        user.get(path()).andExpect(jsonPath("$.countries[0].weight").value(90.0));
    }

    @Test
    void aJustEtfProfileCanBeTheLinkedPage() throws Exception {
        justEtf.program(isin, world());

        link("https://www.justetf.com/it/etf-profile.html?isin=" + isin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.issuer").value("JUSTETF"))
                .andExpect(jsonPath("$.source.url").value("https://www.justetf.com/en/etf-profile.html?isin=" + isin))
                .andExpect(jsonPath("$.countriesOrigin").value("PAGE"))
                .andExpect(jsonPath("$.sectorsOrigin").value("PAGE"))
                .andExpect(jsonPath("$.justEtfUrl").value(nullValue()));
        assertThat(justEtf.reads(isin)).isEqualTo(1);

        // Another fund's profile is refused like any other page.
        String otherIsin = TestIsins.next();
        justEtf.program(otherIsin, new FetchedExposure(otherIsin, world().countries(), world().sectors()));
        link("https://www.justetf.com/en/etf-profile.html?isin=" + otherIsin)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_ISIN_MISMATCH"));
    }

    @Test
    void changingTheAssetClassOfALinkedInstrumentReadsThePageAgain() throws Exception {
        pages.program(slug, world());
        link(url(slug)).andExpect(status().isOk()).andExpect(jsonPath("$.sectors", hasSize(2)));
        int reads = pages.reads(slug);

        user.put("/api/instruments/" + instrument, """
                        {"isin":"%s","name":"World ETF","currency":"EUR","assetClass":"BOND"}""".formatted(isin)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject(
                        "select count(*) from instrument where id = ? and exposure_fetched_at is null",
                        Integer.class,
                        instrument))
                .isEqualTo(1);

        user.get("/api/instruments").andExpect(status().isOk());
        awaitTrue(() -> {
            try {
                return Api.read(user.get(path()), "$.sectors.length()").equals(0);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(pages.reads(slug)).isEqualTo(reads + 1);
        user.get(path())
                .andExpect(jsonPath("$.countries", hasSize(3)))
                .andExpect(jsonPath("$.source.fetchedAt").value(notNullValue()));
    }

    @Test
    void typingIsRefusedWhileLinkedAndUnlinkingKeepsTheWeights() throws Exception {
        pages.program(slug, world());
        link(url(slug)).andExpect(status().isOk());
        String weights = """
                {"countries":[{"key":"US","weight":50}],"sectors":[]}""";

        user.put(path(), weights)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXPOSURE_LINKED"));

        user.delete(path() + "-source")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value(nullValue()))
                .andExpect(jsonPath("$.countries", hasSize(3)))
                .andExpect(jsonPath("$.countriesOrigin").value("TYPED"))
                .andExpect(jsonPath("$.sectors", hasSize(2)))
                .andExpect(jsonPath("$.sectorsOrigin").value("TYPED"));
        user.get("/api/instruments")
                .andExpect(jsonPath("$[?(@.id == %d)].exposureSource".formatted(instrument))
                        .value(contains(nullValue())));
        assertThat(jdbc.queryForObject(
                        "select count(*) from instrument where id = ? and exposure_as_of is null"
                                + " and exposure_fetched_at is null and exposure_fetch_error is null"
                                + " and exposure_source_issuer is null",
                        Integer.class,
                        instrument))
                .isEqualTo(1);

        user.put(path(), weights).andExpect(status().isOk()).andExpect(jsonPath("$.countries", hasSize(1)));
        // Unlinked equity fund: "refresh now" reads justETF by ISIN (which does not cover it here); typed lists stay.
        refresh()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", hasSize(1)))
                .andExpect(jsonPath("$.countriesOrigin").value("TYPED"))
                .andExpect(jsonPath("$.automatic.fetchedAt").value(notNullValue()))
                .andExpect(jsonPath("$.automatic.error").value(nullValue()));
    }

    @Test
    void aStaleLinkIsReadAgainInTheBackgroundWhenTheReportIsServed() throws Exception {
        pages.program(slug, world());
        link(url(slug)).andExpect(status().isOk());
        // A fresh link elsewhere is not read again.
        String freshSlug = slug + "-fresh";
        String freshIsin = TestIsins.next();
        long fresh = create(freshIsin, "EQUITY");
        pages.program(freshSlug, new FetchedExposure(freshIsin, world().countries(), world().sectors()));
        user.put("/api/instruments/" + fresh + "/exposure-source", """
                {"url":"%s"}""".formatted(url(freshSlug)))
                .andExpect(status().isOk());
        int freshReads = pages.reads(freshSlug);

        jdbc.update(
                "update instrument set exposure_fetched_at = ? where id = ?",
                Timestamp.from(clock.instant().minus(Duration.ofDays(30))),
                instrument);
        pages.program(slug, new FetchedExposure(isin, dimension(DEC_10, "US", "80"), world().sectors()));

        user.get("/api/reports/exposure").andExpect(status().isOk());

        awaitTrue(() -> {
            try {
                return Api.read(user.get(path()), "$.countries.length()").equals(1);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        user.get(path())
                .andExpect(jsonPath("$.countries[0].key").value("US"))
                .andExpect(jsonPath("$.countries[0].weight").value(80.0))
                .andExpect(jsonPath("$.source.error").value(nullValue()));
        assertThat(pages.reads(freshSlug)).isEqualTo(freshReads);
    }

    @Test
    void aSlowRefreshFinishingAfterAnUnlinkIsDropped() throws Exception {
        pages.program(slug, world());
        link(url(slug)).andExpect(status().isOk());
        pages.program(slug, new FetchedExposure(isin, dimension(DEC_10, "US", "99"), Dimension.EMPTY));
        CountDownLatch release = fetcher.hold(slug);

        AtomicReference<ResultActions> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread slow = new Thread(() -> {
            try {
                result.set(refresh());
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        slow.start();
        assertThat(fetcher.awaitHeld(slug)).isTrue();

        user.delete(path() + "-source").andExpect(status().isOk());
        release.countDown();
        slow.join(10_000);

        assertThat(failure.get()).isNull();
        result.get().andExpect(status().isOk()).andExpect(jsonPath("$.source").value(nullValue()));
        user.get(path())
                .andExpect(jsonPath("$.source").value(nullValue()))
                .andExpect(jsonPath("$.countries", hasSize(3)))
                .andExpect(jsonPath("$.sectors", hasSize(2)));
    }

    @Test
    void aBondFundsSectorsAreIgnoredAndOnlyItsCountriesRead() throws Exception {
        String bondIsin = TestIsins.next();
        instrument = create(bondIsin, "BOND");
        pages.program(
                slug,
                new FetchedExposure(
                        bondIsin,
                        dimension(LocalDate.of(2026, 11, 30), "FR", "26.41", "IT", "22.87", "DE", "18.95"),
                        Dimension.failed("Unknown sector on the Vanguard page: Treasury/Federal (TSY)")));

        link(url(slug))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[*].key").value(contains("FR", "IT", "DE")))
                .andExpect(jsonPath("$.sectors", empty()))
                .andExpect(jsonPath("$.source.asOf").value("2026-11-30"));

        // Countries only is not enough when the page has none.
        pages.program(slug, new FetchedExposure(bondIsin, Dimension.EMPTY, world().sectors()));
        refresh()
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("The page no longer has country weights"));

        // Another bond fund whose page never had countries: justETF's are used, and the link works.
        String otherBond = TestIsins.next();
        instrument = create(otherBond, "BOND");
        String other = slug + "-bond";
        pages.program(other, new FetchedExposure(otherBond, Dimension.EMPTY, world().sectors()));
        link(url(other))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail")
                        .value("The page has no country weights (only countries are read for non-equity funds)"));
        justEtf.program(otherBond, new FetchedExposure(otherBond, dimension(DEC_10, "DE", "40"), Dimension.EMPTY));
        link(url(other))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[0].key").value("DE"))
                .andExpect(jsonPath("$.countriesOrigin").value("JUSTETF"))
                .andExpect(jsonPath("$.sectors", empty()));
    }

    private void assertNothingSaved() throws Exception {
        user.get(path())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value(nullValue()))
                .andExpect(jsonPath("$.updatedAt").value(nullValue()))
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.sectors", empty()));
        assertThat(jdbc.queryForObject(
                        "select count(*) from instrument where id = ? and exposure_fetched_at = ?"
                                + " and exposure_fetch_error is null and exposure_source_issuer is null",
                        Integer.class,
                        instrument,
                        createdFetchedAt))
                .isEqualTo(1);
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
