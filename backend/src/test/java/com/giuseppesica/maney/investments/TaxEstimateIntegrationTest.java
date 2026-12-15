package com.giuseppesica.maney.investments;

import static com.giuseppesica.maney.support.Api.id;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentQuote;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The tax estimate of the holdings by the Italian rules (docs/phase-3-investments.md, "Estimated tax"), the totals with
 * an unpriced position and the instruments' tax treatment, through the API against a real Postgres. Quotes are seeded
 * with the repositories (market data is off); every instrument is fresh and quoted in EUR.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class TaxEstimateIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentRepository instruments;

    @Autowired
    private InstrumentQuoteRepository quotes;

    private Api.User user;
    private long broker;

    @BeforeEach
    void newUser() throws Exception {
        user = new Api(mvc).newUser();
        broker = id(user.post("/api/accounts", """
                        {"name":"Broker","type":"BROKER","currency":"EUR"}""").andExpect(status().isCreated()));
    }

    /** A fresh instrument with the treatment its asset class implies, unless {@code treatment} is given. */
    private Instrument instrument(String name, AssetClass assetClass, String taxRate, TaxTreatment treatment) {
        Instrument instrument = new Instrument(TestIsins.next(), name, "EUR", assetClass, new BigDecimal(taxRate));
        if (treatment != null) {
            instrument.setTaxTreatment(treatment);
        }
        return instruments.save(instrument);
    }

    private Instrument etf(String name) {
        return instrument(name, AssetClass.EQUITY, "0.26", null);
    }

    private Instrument etc(String name) {
        return instrument(name, AssetClass.COMMODITY, "0.26", null);
    }

    /** Buys {@code qty} for {@code cost} and quotes the instrument at {@code price} (null: no quote). */
    private void hold(Instrument instrument, String qty, String cost, String price) throws Exception {
        user.post("/api/trades", """
                        {"date":"2026-06-01","side":"BUY","instrumentId":%d,"accountId":%d,"quantity":%s,"amount":%s}""".formatted(instrument.getId(), broker, qty, cost))
                .andExpect(status().isCreated());
        if (price != null) {
            InstrumentQuote quote = new InstrumentQuote(instrument.getId());
            quote.setPrice(new BigDecimal(price));
            quote.setCurrency("EUR");
            quote.setQuotedAt(Instant.parse("2026-12-11T10:00:00Z"));
            quote.setFetchedAt(Instant.parse("2026-12-11T10:00:30Z"));
            quote.setSource("test");
            quotes.save(quote);
        }
    }

    @Test
    void fundGainsAreTaxedAloneAndNoLossReducesThem() throws Exception {
        hold(etf("A World"), "10", "1000", "120"); // +200 at 26%
        hold(instrument("B Govt bonds", AssetClass.BOND, "0.125", null), "10", "1000", "108"); // +80 at 12.5%
        hold(etf("C Emerging"), "10", "1000", "70"); // -300

        user.get("/api/holdings")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positions[*].taxTreatment", contains("FUND", "FUND", "FUND")))
                .andExpect(jsonPath("$.positions[*].unrealizedGain", contains(200.00, 80.00, -300.00)))
                .andExpect(jsonPath("$.positions[*].estimatedTax", contains(52.00, 10.00, 0.00)))
                .andExpect(jsonPath("$.positions[*].netGain", contains(148.00, 70.00, -300.00)))
                .andExpect(jsonPath("$.totals.estimatedTax").value(62.00))
                .andExpect(jsonPath("$.totals.netGain").value(-82.00))
                // No ETC or share gain absorbs the ETF loss: all of it is left for the future.
                .andExpect(jsonPath("$.totals.offsettableLosses").value(300.00))
                .andExpect(jsonPath("$.totals.lossTaxCredit").value(78.00));
    }

    @Test
    void anEtcGainIsReducedByEtfAndEtcLossesButAnEtfGainIsNot() throws Exception {
        hold(etc("A Gold"), "10", "1000", "150"); // +500, OTHER
        hold(etc("B Silver"), "10", "1000", "90"); // -100, OTHER
        hold(etf("C Emerging"), "10", "1000", "80"); // -200, FUND
        hold(etf("D World"), "10", "1000", "110"); // +100, FUND

        // Losses 300 against 500 of ETC gains: 200 taxed, (500 × 26%) × 200/500 = 52; the ETF gain alone: 26.
        user.get("/api/holdings")
                .andExpect(jsonPath("$.positions[*].taxTreatment", contains("OTHER", "OTHER", "FUND", "FUND")))
                .andExpect(jsonPath("$.positions[*].estimatedTax", contains(52.00, 0.00, 0.00, 26.00)))
                .andExpect(jsonPath("$.totals.estimatedTax").value(78.00))
                .andExpect(jsonPath("$.totals.netGain").value(222.00))
                .andExpect(jsonPath("$.totals.offsettableLosses").value(0.00))
                .andExpect(jsonPath("$.totals.lossTaxCredit").value(0.00));
    }

    @Test
    void etcGainsReducedByPartOfTheLossesAreRoundedToAddUp() throws Exception {
        hold(etc("A Gold"), "3", "300", "133.33"); // +99.99
        hold(etc("B Platinum"), "7", "700", "114.29"); // +100.03
        hold(etf("C Emerging"), "10", "1000", "85"); // -150
        // A share is OTHER even though its asset class is EQUITY.
        hold(instrument("D Share", AssetClass.EQUITY, "0.26", TaxTreatment.OTHER), "1", "100", "70"); // -30

        // 20.02 left taxable: 5.2052 in all, 2.6021 and 2.6031 → 2.60 and 2.61.
        user.get("/api/holdings")
                .andExpect(jsonPath("$.positions[*].estimatedTax", contains(2.60, 2.61, 0.00, 0.00)))
                .andExpect(jsonPath("$.totals.estimatedTax").value(5.21))
                .andExpect(jsonPath("$.totals.offsettableLosses").value(0.00));
    }

    @Test
    void lossesLargerThanTheEtcGainsCancelTheirTaxAndShowInThePerformance() throws Exception {
        hold(etc("A Gold"), "10", "1000", "110"); // +100, OTHER
        hold(etf("B Emerging"), "10", "1000", "80"); // -200, FUND
        hold(etf("C World"), "10", "1000", "130"); // +300, FUND

        user.get("/api/holdings")
                .andExpect(jsonPath("$.positions[*].estimatedTax", contains(0.00, 0.00, 78.00)))
                .andExpect(jsonPath("$.totals.estimatedTax").value(78.00))
                .andExpect(jsonPath("$.totals.netGain").value(122.00))
                .andExpect(jsonPath("$.totals.offsettableLosses").value(100.00))
                .andExpect(jsonPath("$.totals.lossTaxCredit").value(26.00));

        // The gain breakdown since the first trade carries the same figures.
        user.get("/api/reports/performance")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instruments[*].estimatedTax", contains(0.00, 0.00, 78.00)))
                .andExpect(jsonPath("$.total.grossGain").value(200.00))
                .andExpect(jsonPath("$.total.estimatedTax").value(78.00))
                .andExpect(jsonPath("$.total.netGain").value(122.00))
                .andExpect(jsonPath("$.total.offsettableLosses").value(100.00))
                .andExpect(jsonPath("$.total.lossTaxCredit").value(26.00));

        // The net worth subtracts the same estimated tax.
        user.get("/api/reports/net-worth")
                .andExpect(jsonPath("$.investments.estimatedTax").value(78.00));
    }

    @Test
    void totalsLeaveTheUnpricedPositionsOutOfTheCostBasis() throws Exception {
        hold(etf("A World"), "10", "1000", "110");
        hold(etf("B Unquoted"), "4", "400", null);
        // An unpriced loss or gain is unknown: it does not enter the pool of losses.
        hold(etc("C Gold"), "1", "100", "150");

        user.get("/api/holdings")
                .andExpect(jsonPath("$.positions[1].marketValue").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.totals.costBasis").value(1100.00))
                .andExpect(jsonPath("$.totals.marketValue").value(1250.00))
                .andExpect(jsonPath("$.totals.unrealizedGain").value(150.00))
                .andExpect(jsonPath("$.totals.unvaluedCostBasis").value(400.00))
                .andExpect(jsonPath("$.totals.missingPrices").value(1))
                .andExpect(jsonPath("$.totals.estimatedTax").value(39.00));

        user.get("/api/reports/net-worth")
                .andExpect(jsonPath("$.investments.marketValue").value(1250.00))
                .andExpect(jsonPath("$.investments.costBasis").value(1100.00))
                .andExpect(jsonPath("$.investments.unrealizedGain").value(150.00))
                .andExpect(jsonPath("$.investments.missingPrices").value(1));
    }

    @Test
    void holdingsWithoutUnpricedPositionsReportNoUnvaluedCost() throws Exception {
        hold(etf("A World"), "10", "1000", "110");

        user.get("/api/holdings")
                .andExpect(jsonPath("$.totals.costBasis").value(1000.00))
                .andExpect(jsonPath("$.totals.unvaluedCostBasis").value(0.00))
                .andExpect(jsonPath("$.totals.missingPrices").value(0));
    }

    @Test
    void theTaxTreatmentDefaultsFromTheAssetClassAndUpdatesKeepIt() throws Exception {
        String gold = TestIsins.next();
        long goldId = id(user.post("/api/instruments", """
                        {"isin":"%s","name":"Gold ETC","currency":"EUR","assetClass":"COMMODITY"}""".formatted(gold))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.taxTreatment").value("OTHER")));
        user.post("/api/instruments", """
                        {"isin":"%s","name":"World ETF","currency":"EUR","assetClass":"EQUITY"}""".formatted(TestIsins.next()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.taxTreatment").value("FUND"));
        String share = TestIsins.next();
        long shareId = id(user.post("/api/instruments", """
                        {"isin":"%s","name":"A share","currency":"EUR","assetClass":"EQUITY","taxTreatment":"OTHER"}""".formatted(share))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.taxTreatment").value("OTHER")));

        // Without a treatment an update keeps the current one, even when the asset class changes.
        user.put("/api/instruments/" + shareId, """
                        {"isin":"%s","name":"A share","currency":"EUR","assetClass":"OTHER"}""".formatted(share))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taxTreatment").value("OTHER"));
        user.put("/api/instruments/" + goldId, """
                        {"isin":"%s","name":"Gold fund","currency":"EUR","assetClass":"COMMODITY","taxTreatment":"FUND"}""".formatted(gold))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taxTreatment").value("FUND"));
        user.get("/api/instruments")
                .andExpect(jsonPath("$[?(@.id == " + goldId + ")].taxTreatment", contains("FUND")))
                .andExpect(jsonPath("$[?(@.id == " + shareId + ")].taxTreatment", contains("OTHER")));

        user.post("/api/instruments", """
                        {"isin":"%s","name":"Bad","currency":"EUR","assetClass":"EQUITY","taxTreatment":"SHARE"}""".formatted(TestIsins.next())).andExpect(status().isBadRequest());
    }
}
