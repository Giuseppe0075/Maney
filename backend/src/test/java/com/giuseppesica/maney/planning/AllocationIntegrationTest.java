package com.giuseppesica.maney.planning;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentQuote;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Allocation targets and the allocation endpoint through the API. Market data is off: instruments and quotes are seeded
 * with the repositories (the catalog is global, so every test uses fresh ISINs).
 *
 * <p>Every test's user holds, bought on 2026-11-02 from a broker account with 10,000:
 *
 * <ul>
 *   <li>World (equity, 26%): 10 for 1,000, quoted 120 → 1,200;
 *   <li>Emerging (equity, 26%): 5 for 500, quoted 80 → 400;
 *   <li>BTP (bond, 12.5%): 20 for 300, quoted 20 → 400;
 * </ul>
 *
 * Invested: 2,000 (equity 80%, bonds 20%). Liquidity: 10,000 − 1,800 = 8,200.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, PlanningTestClock.class})
class AllocationIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentRepository instruments;

    @Autowired
    private InstrumentQuoteRepository quotes;

    private Api api;
    private Api.User user;
    private Instrument world;
    private Instrument emerging;
    private Instrument btp;
    private long broker;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc);
        user = api.newUser();
        broker = id(user.post("/api/accounts", """
                        {"name":"Broker","type":"BROKER","currency":"EUR"}""").andExpect(status().isCreated()));
        user.post("/api/accounts/" + broker + "/balance", """
                        {"balance":10000,"date":"2026-01-01"}""").andExpect(status().isOk());
        world = instrument("World", AssetClass.EQUITY, "0.26", "120");
        emerging = instrument("Emerging", AssetClass.EQUITY, "0.26", "80");
        btp = instrument("BTP", AssetClass.BOND, "0.125", "20");
        buy(world, broker, "10", "1000");
        buy(emerging, broker, "5", "500");
        buy(btp, broker, "20", "300");
    }

    private Instrument instrument(String name, AssetClass assetClass, String taxRate, String price) throws Exception {
        Instrument instrument = instruments.save(new Instrument(TestIsins.next(), name, "EUR", assetClass));
        user.addInstrument(instrument.getIsin(), taxRate, null);
        if (price != null) {
            InstrumentQuote quote = new InstrumentQuote(instrument.getId());
            quote.setPrice(new BigDecimal(price));
            quote.setCurrency("EUR");
            quote.setQuotedAt(Instant.parse("2026-12-11T10:00:00Z"));
            quote.setFetchedAt(Instant.parse("2026-12-11T10:00:30Z"));
            quote.setSource("test");
            quotes.save(quote);
        }
        return instrument;
    }

    private void buy(Instrument instrument, long accountId, String quantity, String amount) throws Exception {
        user.linkInstrument(instrument.getIsin());
        user.post("/api/trades", """
                        {"date":"2026-11-02","side":"BUY","instrumentId":%d,"accountId":%d,"quantity":%s,"amount":%s}""".formatted(instrument.getId(), accountId, quantity, amount))
                .andExpect(status().isCreated());
    }

    private ResultActions putTargets(Api.User owner, String targets, String liquidityTarget) throws Exception {
        return owner.put("/api/allocation/targets", """
                {"targets":[%s],"liquidityTarget":%s}""".formatted(targets, liquidityTarget));
    }

    private static String target(String key, String pct) {
        return """
                {"key":"%s","targetPct":%s}""".formatted(key, pct);
    }

    private static String key(Instrument instrument) {
        return "instrument:" + instrument.getId();
    }

    @Test
    void classLevelAllocationWithContributionAndRebalancing() throws Exception {
        putTargets(user, target("equity", "60") + "," + target("BOND", "40"), "5000")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("ASSET_CLASS"))
                .andExpect(jsonPath("$.targets[*].key", contains("BOND", "EQUITY")))
                .andExpect(jsonPath("$.liquidityTarget").value(5000.00));

        user.get("/api/allocation?amount=500")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.refreshing").value(false))
                .andExpect(jsonPath("$.level").value("ASSET_CLASS"))
                .andExpect(jsonPath("$.invested").value(2000.00))
                .andExpect(jsonPath("$.missingPrices").value(0))
                .andExpect(jsonPath("$.liquidity.current").value(8200.00))
                .andExpect(jsonPath("$.liquidity.target").value(5000.00))
                .andExpect(jsonPath("$.liquidity.available").value(3200.00))
                .andExpect(jsonPath("$.contributionAmount").value(500.00))
                .andExpect(jsonPath("$.items[*].key", contains("EQUITY", "BOND")))
                .andExpect(jsonPath("$.items[0].value").value(1600.00))
                .andExpect(jsonPath("$.items[0].currentPct").value(80.00))
                .andExpect(jsonPath("$.items[0].targetPct").value(60.00))
                .andExpect(jsonPath("$.items[0].driftPct").value(20.00))
                .andExpect(jsonPath("$.items[0].driftAmount").value(400.00))
                // 2,500 after the contribution: bonds' target is 1,000, 600 away, so all 500 goes to bonds.
                .andExpect(jsonPath("$.items[0].contribution").value(0.00))
                .andExpect(jsonPath("$.items[0].afterPct").value(64.00))
                .andExpect(jsonPath("$.items[1].contribution").value(500.00))
                .andExpect(jsonPath("$.items[1].afterPct").value(36.00))
                // Selling 400 of equity: World realizes 400 × 200/1,600 = 50 → 13.00 at 26%; Emerging is at a loss.
                .andExpect(jsonPath("$.items[0].rebalanceAmount").value(-400.00))
                .andExpect(jsonPath("$.items[0].rebalanceTax").value(13.00))
                .andExpect(jsonPath("$.items[1].rebalanceAmount").value(400.00))
                .andExpect(jsonPath("$.items[1].rebalanceTax").value(0.00))
                .andExpect(jsonPath("$.rebalancing.buys").value(400.00))
                .andExpect(jsonPath("$.rebalancing.sells").value(400.00))
                .andExpect(jsonPath("$.rebalancing.estimatedTax").value(13.00));

        // Without an amount there is no split.
        user.get("/api/allocation")
                .andExpect(jsonPath("$.contributionAmount").value(nullValue()))
                .andExpect(jsonPath("$.items[0].contribution").value(nullValue()));
    }

    @Test
    void instrumentLevelAllocation() throws Exception {
        putTargets(
                        user,
                        target(key(world), "50") + "," + target(key(emerging), "25") + "," + target(key(btp), "25"),
                        "null")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("INSTRUMENT"))
                .andExpect(jsonPath("$.targets[?(@.key == '" + key(btp) + "')].name", contains("BTP")))
                .andExpect(jsonPath("$.liquidityTarget").value(nullValue()));

        ResultActions allocation = user.get("/api/allocation?amount=333.33")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("INSTRUMENT"))
                .andExpect(jsonPath("$.liquidity.target").value(nullValue()))
                .andExpect(jsonPath("$.liquidity.available").value(nullValue()))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.items[0].key").value(key(world)))
                .andExpect(jsonPath("$.items[0].instrumentId").value(world.getId()))
                .andExpect(jsonPath("$.items[0].name").value("World"))
                .andExpect(jsonPath("$.items[0].currentPct").value(60.00))
                .andExpect(jsonPath("$.items[0].contribution").value(0.00))
                // World sells 200 and realizes 200 × 200/1,200 = 33.33 → 8.67 at 26%.
                .andExpect(jsonPath("$.items[0].rebalanceAmount").value(-200.00))
                .andExpect(jsonPath("$.items[0].rebalanceTax").value(8.67));
        // Emerging and BTP (both at 16 per target point, World at 24) share the money equally: 166.665 each, the
        // extra cent on one of them, so the split sums exactly to the amount.
        List<Number> contributions = read(allocation, "$.items[*].contribution");
        assertThat(contributions.stream()
                        .map(n -> new BigDecimal(n.toString()))
                        .reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("333.33");
        assertThat(contributions.subList(1, 3))
                .extracting(Number::doubleValue)
                .containsExactlyInAnyOrder(166.66, 166.67);

        // BTP left without a target: sold entirely, its 100 of gain taxed at 12.5%.
        putTargets(user, target(key(world), "70") + "," + target(key(emerging), "30"), "null")
                .andExpect(status().isOk());
        user.get("/api/allocation")
                .andExpect(jsonPath("$.items[?(@.key == '" + key(btp) + "')].targetPct", contains(0.0)))
                .andExpect(jsonPath("$.items[?(@.key == '" + key(btp) + "')].rebalanceAmount", contains(-400.0)))
                .andExpect(jsonPath("$.items[?(@.key == '" + key(btp) + "')].rebalanceTax", contains(12.5)));
    }

    @Test
    void aPositionWithoutPriceBlocksContributionAndRebalancing() throws Exception {
        // Gold (other) bought for 3,000 and never quoted: without it bonds look underweight and gold looks empty.
        Instrument gold = instrument("Gold", AssetClass.OTHER, "0.26", null);
        buy(gold, broker, "1", "3000");
        putTargets(user, target("EQUITY", "50") + "," + target("BOND", "20") + "," + target("OTHER", "30"), "null")
                .andExpect(status().isOk());

        user.get("/api/allocation?amount=500")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invested").value(2000.00))
                .andExpect(jsonPath("$.missingPrices").value(1))
                .andExpect(jsonPath("$.contributionAmount").value(nullValue()))
                .andExpect(jsonPath("$.rebalancing").value(nullValue()))
                .andExpect(jsonPath("$.items[*].key", contains("EQUITY", "OTHER", "BOND")))
                .andExpect(jsonPath("$.items[*].missingPrice", contains(false, true, false)))
                .andExpect(jsonPath("$.items[*].contribution", contains(nullValue(), nullValue(), nullValue())))
                .andExpect(jsonPath("$.items[*].rebalanceAmount", contains(nullValue(), nullValue(), nullValue())))
                .andExpect(jsonPath("$.items[*].rebalanceTax", contains(nullValue(), nullValue(), nullValue())))
                .andExpect(jsonPath("$.items[*].afterPct", contains(nullValue(), nullValue(), nullValue())))
                // Priced lines keep weight, target and drift (over the priced total).
                .andExpect(jsonPath("$.items[0].currentPct").value(80.00))
                .andExpect(jsonPath("$.items[0].targetPct").value(50.00))
                .andExpect(jsonPath("$.items[0].driftPct").value(30.00))
                .andExpect(jsonPath("$.items[0].driftAmount").value(600.00))
                // The unpriced line: no weight, no drift.
                .andExpect(jsonPath("$.items[1].value").value(0.00))
                .andExpect(jsonPath("$.items[1].targetPct").value(30.00))
                .andExpect(jsonPath("$.items[1].currentPct").value(nullValue()))
                .andExpect(jsonPath("$.items[1].driftPct").value(nullValue()))
                .andExpect(jsonPath("$.items[1].driftAmount").value(nullValue()));

        // Once it is quoted (3,000), everything is computed again.
        InstrumentQuote quote = new InstrumentQuote(gold.getId());
        quote.setPrice(new BigDecimal("3000"));
        quote.setCurrency("EUR");
        quote.setQuotedAt(Instant.parse("2026-12-11T10:00:00Z"));
        quote.setFetchedAt(Instant.parse("2026-12-11T10:00:30Z"));
        quote.setSource("test");
        quotes.save(quote);
        user.get("/api/allocation?amount=500")
                .andExpect(jsonPath("$.missingPrices").value(0))
                .andExpect(jsonPath("$.contributionAmount").value(500.00))
                .andExpect(jsonPath("$.items[*].missingPrice", contains(false, false, false)))
                .andExpect(jsonPath("$.rebalancing.buys").exists());
    }

    @Test
    void withoutTargetsOnlyTheCurrentWeights() throws Exception {
        user.get("/api/allocation/targets")
                .andExpect(jsonPath("$.level").value(nullValue()))
                .andExpect(jsonPath("$.targets", empty()));
        user.get("/api/allocation?amount=100")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("ASSET_CLASS"))
                .andExpect(jsonPath("$.contributionAmount").value(nullValue()))
                .andExpect(jsonPath("$.rebalancing").value(nullValue()))
                .andExpect(jsonPath("$.items[*].key", contains("EQUITY", "BOND")))
                .andExpect(jsonPath("$.items[0].currentPct").value(80.00))
                .andExpect(jsonPath("$.items[0].targetPct").value(nullValue()))
                .andExpect(jsonPath("$.liquidity.current").value(8200.00));
    }

    @Test
    void targetValidation() throws Exception {
        putTargets(user, target("EQUITY", "60") + "," + target("BOND", "40"), "null")
                .andExpect(status().isOk());

        // Not summing to 100 (± 0.01).
        putTargets(user, target("EQUITY", "60") + "," + target("BOND", "39"), "null")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TARGETS_SUM"));
        putTargets(user, target("EQUITY", "60") + "," + target("BOND", "40.02"), "null")
                .andExpect(status().isBadRequest());
        // Mixed levels, unknown keys, duplicates, unknown instruments.
        putTargets(user, target("EQUITY", "50") + "," + target(key(world), "50"), "null")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TARGETS_MIXED_LEVELS"));
        putTargets(user, target("CRYPTO", "100"), "null")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TARGETS_UNKNOWN_KEY"));
        putTargets(user, target("EQUITY", "50") + "," + target("equity", "50"), "null")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TARGETS_DUPLICATE"));
        putTargets(user, target("instrument:999999999", "100"), "null")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_INSTRUMENT"));
        // An instrument in Maney but not in the user's list is unknown to them too.
        Instrument notMine = instruments.save(new Instrument(TestIsins.next(), "Not mine", "EUR", AssetClass.EQUITY));
        putTargets(user, target(key(notMine), "100"), "null")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_INSTRUMENT"));
        putTargets(user, target("instrument:abc", "100"), "null").andExpect(status().isBadRequest());
        // Bean validation: percent out of range, too many decimals, missing list, negative liquidity target.
        putTargets(user, target("EQUITY", "0") + "," + target("BOND", "100"), "null")
                .andExpect(status().isBadRequest());
        putTargets(user, target("EQUITY", "101"), "null").andExpect(status().isBadRequest());
        putTargets(user, target("EQUITY", "50.00001") + "," + target("BOND", "49.99999"), "null")
                .andExpect(status().isBadRequest());
        user.put("/api/allocation/targets", "{}").andExpect(status().isBadRequest());
        putTargets(user, target("EQUITY", "100"), "-1").andExpect(status().isBadRequest());
        // Nothing changed.
        user.get("/api/allocation/targets").andExpect(jsonPath("$.targets[*].key", contains("BOND", "EQUITY")));

        // Within the tolerance: 99.9999.
        putTargets(
                        user,
                        target("EQUITY", "33.3333") + "," + target("BOND", "33.3333") + ","
                                + target("COMMODITY", "33.3333"),
                        "null")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targets", hasSize(3)));
        // Bad amounts.
        user.get("/api/allocation?amount=-5").andExpect(status().isBadRequest());
        user.get("/api/allocation?amount=0")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CONTRIBUTION_AMOUNT"));
        user.get("/api/allocation?amount=1.234").andExpect(status().isBadRequest());
        user.get("/api/allocation?amount=abc").andExpect(status().isBadRequest());
        // An empty list clears the targets.
        putTargets(user, "", "null")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value(nullValue()))
                .andExpect(jsonPath("$.targets", empty()));
    }

    @Test
    void targetsAreUserScoped() throws Exception {
        putTargets(user, target("EQUITY", "100"), "1000").andExpect(status().isOk());
        Api.User other = api.newUser();
        other.get("/api/allocation/targets")
                .andExpect(jsonPath("$.targets", empty()))
                .andExpect(jsonPath("$.liquidityTarget").value(nullValue()));
        other.get("/api/allocation")
                .andExpect(jsonPath("$.invested").value(0.00))
                .andExpect(jsonPath("$.items", empty()))
                .andExpect(jsonPath("$.liquidity.current").value(0.00));
        // The other user's replacement does not touch the first user's targets.
        putTargets(other, target("BOND", "100"), "null").andExpect(status().isOk());
        user.get("/api/allocation/targets")
                .andExpect(jsonPath("$.targets[*].key", contains("EQUITY")))
                .andExpect(jsonPath("$.liquidityTarget").value(1000.00));
    }
}
