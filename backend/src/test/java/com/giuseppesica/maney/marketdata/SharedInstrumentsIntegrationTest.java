package com.giuseppesica.maney.marketdata;

import static com.giuseppesica.maney.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.model.ProductType;
import com.giuseppesica.maney.marketdata.service.InstrumentCatalog;
import com.giuseppesica.maney.marketdata.service.IsinResolver;
import com.giuseppesica.maney.marketdata.service.MarketDataUnavailableException;
import com.giuseppesica.maney.marketdata.service.ResolvedInstrument;
import com.giuseppesica.maney.marketdata.service.SecuritySearch;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Shared instruments (docs/shared-instruments.md) against a real Postgres: one row per ISIN, resolved once by the
 * server, and each user's own list and tax settings. Market data is off, so a fake resolver stands in for justETF.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, SharedInstrumentsIntegrationTest.FakeResolver.class})
class SharedInstrumentsIntegrationTest {

    @TestConfiguration
    static class FakeResolver {
        static final Map<String, ResolvedInstrument> KNOWN = new ConcurrentHashMap<>();
        static final Set<String> DOWN = ConcurrentHashMap.newKeySet();
        static final Map<String, AtomicInteger> CALLS = new ConcurrentHashMap<>();

        static int calls(String isin) {
            return CALLS.computeIfAbsent(isin, i -> new AtomicInteger()).get();
        }

        static final Map<String, List<SecuritySearch.Security>> SECURITIES = new ConcurrentHashMap<>();
        static final Set<String> SEARCH_DOWN = ConcurrentHashMap.newKeySet();

        @Bean
        SecuritySearch securitySearch() {
            return query -> {
                if (SEARCH_DOWN.contains(query)) {
                    throw new MarketDataUnavailableException("down");
                }
                return SECURITIES.getOrDefault(query, List.of());
            };
        }

        @Bean
        IsinResolver isinResolver() {
            return isin -> {
                CALLS.computeIfAbsent(isin, i -> new AtomicInteger()).incrementAndGet();
                if (DOWN.contains(isin)) {
                    throw new MarketDataUnavailableException("down");
                }
                return Optional.ofNullable(KNOWN.get(isin));
            };
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentRepository instruments;

    @Autowired
    private InstrumentCatalog catalog;

    private Api api;
    private Api.User alice;
    private Api.User bob;
    private String isin;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc);
        alice = api.newUser();
        bob = api.newUser();
        isin = TestIsins.next();
        FakeResolver.KNOWN.put(
                isin,
                new ResolvedInstrument(
                        "Vanguard FTSE All-World",
                        ProductType.ETF,
                        AssetClass.EQUITY,
                        "VWCE.DE",
                        "XETRA",
                        "EUR",
                        true));
    }

    private ResultActions add(Api.User user, String json) throws Exception {
        return user.post("/api/instruments", json);
    }

    private long broker(Api.User user) throws Exception {
        return id(user.post("/api/accounts", """
                        {"name":"Broker","type":"BROKER","currency":"EUR"}""").andExpect(status().isCreated()));
    }

    private ResultActions buy(Api.User user, long instrumentId, long account) throws Exception {
        return user.post("/api/trades", """
                        {"date":"2026-06-01","side":"BUY","instrumentId":%d,"accountId":%d,"quantity":1,"amount":100}""".formatted(instrumentId, account));
    }

    @Test
    void twoUsersAddingTheSameIsinShareOneInstrumentWithTheirOwnTaxSettings() throws Exception {
        long id = id(add(alice, """
                        {"isin":"%s","taxRate":0.2}""".formatted(isin.toLowerCase()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.isin").value(isin))
                .andExpect(jsonPath("$.name").value("Vanguard FTSE All-World"))
                .andExpect(jsonPath("$.symbol").value("VWCE.DE"))
                .andExpect(jsonPath("$.exchange").value("XETRA"))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.assetClass").value("EQUITY"))
                .andExpect(jsonPath("$.productType").value("ETF"))
                .andExpect(jsonPath("$.taxRate").value(0.2))
                .andExpect(jsonPath("$.taxTreatment").value("FUND"))
                .andExpect(jsonPath("$.pending").isBoolean()));
        assertThat(FakeResolver.calls(isin)).isEqualTo(1);

        // The second user links the same row: not resolved again, with the defaults.
        add(bob, """
                        {"isin":"%s"}""".formatted(isin))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.taxRate").value(0.26))
                .andExpect(jsonPath("$.taxTreatment").value("FUND"));
        assertThat(FakeResolver.calls(isin)).isEqualTo(1);
        assertThat(instruments.findAll().stream().filter(i -> i.getIsin().equals(isin)))
                .hasSize(1);

        // Each changes only their own settings.
        alice.put("/api/instruments/" + id, """
                        {"taxRate":0.125,"taxTreatment":"OTHER"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taxRate").value(0.125))
                .andExpect(jsonPath("$.taxTreatment").value("OTHER"));
        bob.get("/api/instruments")
                .andExpect(jsonPath("$[?(@.id == %d)].taxRate".formatted(id)).value(0.26))
                .andExpect(
                        jsonPath("$[?(@.id == %d)].taxTreatment".formatted(id)).value("FUND"));
        alice.get("/api/instruments")
                .andExpect(jsonPath("$[?(@.id == %d)].taxRate".formatted(id)).value(0.125));
    }

    @Test
    void anInstrumentNotInTheUsersListIsNotFoundEverywhere() throws Exception {
        long id = id(add(alice, """
                        {"isin":"%s"}""".formatted(isin)).andExpect(status().isCreated()));
        long bobsBroker = broker(bob);

        bob.get("/api/instruments").andExpect(jsonPath("$", empty()));
        bob.get("/api/instruments/" + id + "/exposure").andExpect(status().isNotFound());
        bob.put("/api/instruments/" + id, """
                        {"taxRate":0.26,"taxTreatment":"FUND"}""").andExpect(status().isNotFound());
        bob.delete("/api/instruments/" + id).andExpect(status().isNotFound());
        buy(bob, id, bobsBroker).andExpect(status().isNotFound());

        // Once in their list, all of it works.
        add(bob, """
                        {"isin":"%s"}""".formatted(isin)).andExpect(status().isCreated());
        bob.get("/api/instruments/" + id + "/exposure").andExpect(status().isOk());
        buy(bob, id, bobsBroker).andExpect(status().isCreated());
    }

    @Test
    void anInstrumentWithTradesCannotBeRemovedOneWithoutCan() throws Exception {
        long id = id(add(alice, """
                        {"isin":"%s"}""".formatted(isin)).andExpect(status().isCreated()));
        add(bob, """
                        {"isin":"%s"}""".formatted(isin)).andExpect(status().isCreated());
        buy(alice, id, broker(alice)).andExpect(status().isCreated());

        alice.delete("/api/instruments/" + id)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSTRUMENT_IN_USE"));

        // Bob has no trades in it: removed from his list only.
        bob.delete("/api/instruments/" + id).andExpect(status().isNoContent());
        bob.get("/api/instruments").andExpect(jsonPath("$", empty()));
        alice.get("/api/instruments").andExpect(jsonPath("$[*].id", contains((int) id)));
        assertThat(instruments.findById(id)).isPresent();
        bob.delete("/api/instruments/" + id).andExpect(status().isNotFound());

        // Added again later: linked again, still not resolved again.
        add(bob, """
                        {"isin":"%s"}""".formatted(isin)).andExpect(status().isCreated());
        assertThat(FakeResolver.calls(isin)).isEqualTo(1);
    }

    @Test
    void addingTwiceAnUnknownIsinOrWithTheSourcesDownFails() throws Exception {
        add(alice, """
                        {"isin":"%s"}""".formatted(isin)).andExpect(status().isCreated());
        add(alice, """
                        {"isin":"%s"}""".formatted(isin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_ISIN"));

        String unknown = TestIsins.next();
        add(alice, """
                        {"isin":"%s"}""".formatted(unknown))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INSTRUMENT_NOT_FOUND"));
        assertThat(instruments.findByIsin(unknown)).isEmpty();

        String down = TestIsins.next();
        FakeResolver.DOWN.add(down);
        add(alice, """
                        {"isin":"%s"}""".formatted(down))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("MARKET_DATA_UNAVAILABLE"));
        assertThat(instruments.findByIsin(down)).isEmpty();
        alice.get("/api/instruments").andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void theDefaultTreatmentFollowsTheProduct() throws Exception {
        String etc = TestIsins.next();
        FakeResolver.KNOWN.put(
                etc,
                new ResolvedInstrument(
                        "Physical Gold", ProductType.ETC, AssetClass.COMMODITY, "PPFB.DE", "XETRA", "EUR", true));
        String share = TestIsins.next();
        FakeResolver.KNOWN.put(
                share,
                new ResolvedInstrument("A share", ProductType.STOCK, AssetClass.EQUITY, null, null, "EUR", false));

        add(alice, """
                        {"isin":"%s"}""".formatted(etc)).andExpect(jsonPath("$.taxTreatment").value("OTHER"));
        add(alice, """
                        {"isin":"%s"}""".formatted(share))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.taxTreatment").value("OTHER"))
                .andExpect(jsonPath("$.symbol").value(nullValue()));
        // The user's choice wins over the default.
        add(bob, """
                        {"isin":"%s","taxRate":0.26,"taxTreatment":"FUND"}""".formatted(etc)).andExpect(jsonPath("$.taxTreatment").value("FUND"));
    }

    @Test
    void anIsinKnownOnlyByItsListingIsNoFundAndAResolutionNeverErasesWhatIsKnown() throws Exception {
        // Deutsche Börse's search: no name, type or symbol.
        String share = TestIsins.next();
        FakeResolver.KNOWN.put(share, new ResolvedInstrument(null, null, null, null, "Xetra", "EUR", false));
        add(alice, """
                        {"isin":"%s"}""".formatted(share))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(share))
                .andExpect(jsonPath("$.assetClass").value("OTHER"))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.taxTreatment").value("OTHER"));

        // An instrument already known: a later resolution that knows nothing changes nothing but the resolution time.
        long id = id(add(alice, """
                        {"isin":"%s"}""".formatted(isin)).andExpect(status().isCreated()));
        Instant before = instruments.findById(id).orElseThrow().getListingResolvedAt();
        catalog.applyResolution(
                id, new ResolvedInstrument(null, null, null, null, null, null, false), before.plusSeconds(60));

        Instrument kept = instruments.findById(id).orElseThrow();
        assertThat(kept.getName()).isEqualTo("Vanguard FTSE All-World");
        assertThat(kept.getAssetClass()).isEqualTo(AssetClass.EQUITY);
        assertThat(kept.getProductType()).isEqualTo(ProductType.ETF);
        assertThat(kept.getSymbol()).isEqualTo("VWCE.DE");
        assertThat(kept.getExchange()).isEqualTo("XETRA");
        assertThat(kept.getCurrency()).isEqualTo("EUR");
        assertThat(kept.getListingResolvedAt()).isAfter(before);
    }

    @Test
    void removingAnInstrumentRemovesItsAllocationTarget() throws Exception {
        long id = id(add(alice, """
                        {"isin":"%s"}""".formatted(isin)).andExpect(status().isCreated()));
        alice.put("/api/allocation/targets", """
                        {"targets":[{"key":"instrument:%d","targetPct":100}],"liquidityTarget":null}""".formatted(id)).andExpect(status().isOk());

        alice.delete("/api/instruments/" + id).andExpect(status().isNoContent());

        alice.get("/api/allocation/targets").andExpect(jsonPath("$.targets", empty()));
        alice.put("/api/allocation/targets", """
                        {"targets":[{"key":"EQUITY","targetPct":100}],"liquidityTarget":null}""").andExpect(status().isOk());
    }

    @Test
    void requestsAreValidated() throws Exception {
        add(alice, """
                        {"isin":"IE00B4L5Y984"}""") // wrong check digit
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.isin").exists());
        add(alice, "{}").andExpect(status().isBadRequest());
        add(alice, """
                        {"isin":"%s","taxRate":1.5}""".formatted(isin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.taxRate").exists());
        add(alice, """
                        {"isin":"%s","taxRate":0.12345}""".formatted(isin)).andExpect(status().isBadRequest());
        add(alice, """
                        {"isin":"%s","taxTreatment":"SHARE"}""".formatted(isin)).andExpect(status().isBadRequest());
        assertThat(FakeResolver.calls(isin)).isZero();
    }

    @Test
    void theRemovedEndpointsAreGone() throws Exception {
        long id = id(add(alice, """
                        {"isin":"%s"}""".formatted(isin)).andExpect(status().isCreated()));
        String base = "/api/instruments/" + id;

        assertGone(alice.get("/api/instruments/lookup?q=IWDA"));
        assertGone(alice.post(base + "/refresh", ""));
        assertGone(alice.post(base + "/history", ""));
        assertGone(alice.put(base + "/exposure", """
                        {"countries":[],"sectors":[]}"""));
        assertGone(alice.put(base + "/exposure-source", """
                        {"url":"https://www.ishares.com/uk/individual/en/products/251882/x"}"""));
        assertGone(alice.delete(base + "/exposure-source"));
        assertGone(alice.post(base + "/exposure-source/refresh", ""));
        assertGone(alice.postCsv("/api/import/prices?dryRun=false", "isin,date,close\n" + isin + ",2024-01-04,1\n"));
    }

    private static void assertGone(ResultActions result) {
        assertThat(result.andReturn().getResponse().getStatus()).isIn(404, 405);
    }

    @Test
    void aTickerFindsTheSharesWithItMarkingTheOnesAlreadyInTheList() throws Exception {
        String other = TestIsins.next();
        String ticker = "T" + isin.substring(isin.length() - 6);
        FakeResolver.SECURITIES.put(
                ticker,
                List.of(
                        new SecuritySearch.Security(other, "Listed in Germany", SecuritySearch.Kind.STOCK, "X", ticker),
                        new SecuritySearch.Security(isin, "Home listing", SecuritySearch.Kind.STOCK, ticker, "Y"),
                        new SecuritySearch.Security(
                                TestIsins.next(), "No match", SecuritySearch.Kind.FUND, "Z", null)));
        add(alice, """
                        {"isin":"%s"}""".formatted(isin)).andExpect(status().isCreated());

        alice.get("/api/instruments/search?ticker=" + ticker.toLowerCase())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].isin").value(isin))
                .andExpect(jsonPath("$[0].name").value("Home listing"))
                .andExpect(jsonPath("$[0].kind").value("STOCK"))
                .andExpect(jsonPath("$[0].ticker").value(ticker))
                .andExpect(jsonPath("$[0].inList").value(true))
                .andExpect(jsonPath("$[1].isin").value(other))
                .andExpect(jsonPath("$[1].ticker").value(ticker))
                .andExpect(jsonPath("$[1].inList").value(false));
        // Bob's list is his own.
        bob.get("/api/instruments/search?ticker=" + ticker)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].inList").value(false));
        bob.get("/api/instruments/search?ticker=NOPE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", empty()));
    }

    @Test
    void aTickerSearchRefusesWhatIsNoTickerAndSaysWhenTheSourceIsDown() throws Exception {
        alice.get("/api/instruments/search?ticker=%20").andExpect(status().isBadRequest());
        alice.get("/api/instruments/search?ticker=A%20B").andExpect(status().isBadRequest());
        alice.get("/api/instruments/search?ticker=" + "A".repeat(21)).andExpect(status().isBadRequest());
        alice.get("/api/instruments/search").andExpect(status().isBadRequest());

        FakeResolver.SEARCH_DOWN.add("DOWN");
        alice.get("/api/instruments/search?ticker=down")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("MARKET_DATA_UNAVAILABLE"));
        mvc.perform(get("/api/instruments/search?ticker=AAPL")).andExpect(status().isUnauthorized());
    }
}
