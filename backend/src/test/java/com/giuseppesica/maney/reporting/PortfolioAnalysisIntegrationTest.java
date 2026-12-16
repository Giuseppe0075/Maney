package com.giuseppesica.maney.reporting;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.ExposureDimension;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentExposure;
import com.giuseppesica.maney.marketdata.model.InstrumentExposureRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuote;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The portfolio analysis reports (docs/phase-7-analysis.md) through the API against a real Postgres, in the context of
 * {@link ReportingIntegrationTest}: the clock is fixed at Friday 2026-12-11 12:00 in Rome and market data is off, so
 * quotes and closes are seeded with the repositories.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, ReportingIntegrationTest.FixedClock.class})
class PortfolioAnalysisIntegrationTest {

    private static final String QUOTED_AT = "2026-12-11T10:00:00Z";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentRepository instruments;

    @Autowired
    private InstrumentQuoteRepository quotes;

    @Autowired
    private InstrumentPriceDailyRepository dailyPrices;

    @Autowired
    private InstrumentExposureRepository exposures;

    private Api.User newUser() throws Exception {
        return new Api(mvc).newUser();
    }

    private long broker(Api.User owner) throws Exception {
        long account = id(owner.post("/api/accounts", """
                        {"name":"Broker","type":"BROKER","currency":"EUR"}""").andExpect(status().isCreated()));
        owner.post("/api/accounts/" + account + "/balance", """
                        {"balance":100000,"date":"2025-01-01"}""").andExpect(status().isOk());
        return account;
    }

    private Instrument instrument(String name, AssetClass assetClass) {
        return instruments.save(new Instrument(TestIsins.next(), name, "EUR", assetClass));
    }

    private void quote(Instrument instrument, String price) {
        InstrumentQuote quote = new InstrumentQuote(instrument.getId());
        quote.setPrice(new BigDecimal(price));
        quote.setCurrency(instrument.getCurrency());
        quote.setQuotedAt(Instant.parse(QUOTED_AT));
        quote.setFetchedAt(Instant.parse(QUOTED_AT).plusSeconds(30));
        quote.setSource("test");
        quotes.save(quote);
    }

    private void close(Instrument instrument, String date, String close) {
        dailyPrices.save(new InstrumentPriceDaily(
                instrument.getId(), LocalDate.parse(date), new BigDecimal(close), instrument.getCurrency()));
    }

    /** A trade; {@code accountId} null books it without a cash account (no postings). */
    private void trade(
            Api.User owner,
            String side,
            Instrument instrument,
            Long accountId,
            String date,
            String qty,
            String amount,
            String fees)
            throws Exception {
        owner.linkInstrument(instrument.getIsin());
        owner.post("/api/trades", """
                        {"date":"%s","side":"%s","instrumentId":%d,"accountId":%s,"quantity":%s,"amount":%s,"fees":%s}""".formatted(date, side, instrument.getId(), accountId, qty, amount, fees))
                .andExpect(status().isCreated());
    }

    private void buy(Api.User owner, Instrument instrument, Long accountId, String date, String qty, String amount)
            throws Exception {
        trade(owner, "BUY", instrument, accountId, date, qty, amount, "0");
    }

    /** Saves the weights as the automatic reading does ({@code {"key":"US","weight":60},...}). */
    private void exposure(Api.User owner, Instrument instrument, String countries, String sectors) {
        List<InstrumentExposure> rows = new java.util.ArrayList<>();
        java.util.regex.Matcher m = WEIGHT.matcher(countries);
        while (m.find()) {
            rows.add(new InstrumentExposure(
                    instrument.getId(), ExposureDimension.COUNTRY, m.group(1), new BigDecimal(m.group(2))));
        }
        m = WEIGHT.matcher(sectors);
        while (m.find()) {
            rows.add(new InstrumentExposure(
                    instrument.getId(), ExposureDimension.SECTOR, m.group(1), new BigDecimal(m.group(2))));
        }
        exposures.saveAll(rows);
    }

    private static final java.util.regex.Pattern WEIGHT =
            java.util.regex.Pattern.compile("\\{\"key\":\"(\\w+)\",\"weight\":([\\d.]+)}");

    /** Each dimension's slices plus unclassified add up to the total exactly. */
    private static void assertDimensionsAddUp(ResultActions report) throws Exception {
        BigDecimal total = new BigDecimal(read(report, "$.total").toString());
        for (String dimension : List.of("COUNTRY", "REGION", "SECTOR", "CURRENCY")) {
            List<Object> values = read(report, "$.dimensions." + dimension + ".slices[*].value");
            BigDecimal sum = new BigDecimal(read(report, "$.dimensions." + dimension + ".unclassified.value")
                    .toString());
            for (Object value : values) {
                sum = sum.add(new BigDecimal(value.toString()));
            }
            assertThat(sum).as(dimension).isEqualByComparingTo(total);
        }
    }

    @Test
    void exposureSplitsTheOpenPositionsOfTheUserOnly() throws Exception {
        Api.User user = newUser();
        long broker = broker(user);
        Instrument world = instrument("World", AssetClass.EQUITY);
        Instrument emerging = instrument("Emerging", AssetClass.EQUITY);
        Instrument gold = instrument("Gold", AssetClass.COMMODITY);
        Instrument unquoted = instrument("Unquoted", AssetClass.EQUITY);
        Instrument sold = instrument("Sold", AssetClass.EQUITY);
        quote(world, "120");
        quote(emerging, "100");
        quote(gold, "150");
        quote(sold, "10");
        // Countries add up to 90 and sectors to 50: the rest is OTHER.
        exposure(user, world, """
                {"key":"US","weight":60},{"key":"DE","weight":20},{"key":"JP","weight":10}""", """
                {"key":"INFORMATION_TECHNOLOGY","weight":30},{"key":"FINANCIALS","weight":20}""");
        buy(user, world, broker, "2026-11-02", "10", "1000");
        buy(user, emerging, broker, "2026-11-02", "5", "400");
        buy(user, gold, null, "2026-11-03", "2", "300"); // without a cash account: no postings
        buy(user, unquoted, broker, "2026-11-03", "1", "50");
        buy(user, sold, broker, "2026-11-03", "1", "10");
        trade(user, "SELL", sold, broker, "2026-11-04", "1", "11", "0");

        // Another user holding the same and other instruments changes nothing.
        Api.User other = newUser();
        long otherBroker = broker(other);
        Instrument others = instrument("Others", AssetClass.EQUITY);
        quote(others, "1000");
        buy(other, world, otherBroker, "2026-10-01", "100", "10000");
        buy(other, others, otherBroker, "2026-10-01", "3", "3000");

        // World 1200.00, Emerging 500.00, Gold 300.00; Unquoted has no value.
        ResultActions report = user.get("/api/reports/exposure")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asOf").value("2026-12-11"))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.refreshing").value(false))
                .andExpect(jsonPath("$.total").value(2000.0))
                .andExpect(jsonPath("$.dimensions.COUNTRY.slices[*].key").value(contains("US", "DE", "JP", "OTHER")))
                .andExpect(jsonPath("$.dimensions.COUNTRY.slices[*].value").value(contains(720.0, 240.0, 120.0, 120.0)))
                .andExpect(jsonPath("$.dimensions.COUNTRY.slices[*].weight").value(contains(0.36, 0.12, 0.06, 0.06)))
                .andExpect(jsonPath("$.dimensions.COUNTRY.unclassified.value").value(800.0))
                .andExpect(jsonPath("$.dimensions.COUNTRY.unclassified.weight").value(0.4))
                .andExpect(jsonPath("$.dimensions.REGION.slices[*].key")
                        .value(contains("NORTH_AMERICA", "EUROPE", "JAPAN", "OTHER")))
                .andExpect(jsonPath("$.dimensions.REGION.slices[*].value").value(contains(720.0, 240.0, 120.0, 120.0)))
                .andExpect(jsonPath("$.dimensions.REGION.unclassified.value").value(800.0))
                .andExpect(
                        jsonPath("$.dimensions.CURRENCY.slices[*].key").value(contains("USD", "EUR", "JPY", "OTHER")))
                .andExpect(jsonPath("$.dimensions.CURRENCY.unclassified.value").value(800.0))
                // The gold ETC is its asset class for sectors; the unclassified equity ETF stays unclassified.
                .andExpect(jsonPath("$.dimensions.SECTOR.slices[*].key")
                        .value(contains("INFORMATION_TECHNOLOGY", "ASSET_CLASS_COMMODITY", "FINANCIALS", "OTHER")))
                .andExpect(jsonPath("$.dimensions.SECTOR.slices[*].value").value(contains(360.0, 300.0, 240.0, 600.0)))
                .andExpect(jsonPath("$.dimensions.SECTOR.slices[*].weight").value(contains(0.18, 0.15, 0.12, 0.3)))
                .andExpect(jsonPath("$.dimensions.SECTOR.unclassified.value").value(500.0))
                .andExpect(jsonPath("$.dimensions.SECTOR.unclassified.weight").value(0.25))
                // Every open position, by value; the closed one is not listed.
                .andExpect(jsonPath("$.instruments[*].name").value(contains("World", "Emerging", "Gold", "Unquoted")))
                .andExpect(jsonPath("$.instruments[0].instrumentId").value(world.getId()))
                .andExpect(jsonPath("$.instruments[0].isin").value(world.getIsin()))
                .andExpect(jsonPath("$.instruments[0].assetClass").value("EQUITY"))
                .andExpect(jsonPath("$.instruments[0].value").value(1200.0))
                .andExpect(jsonPath("$.instruments[0].weight").value(0.6))
                .andExpect(jsonPath("$.instruments[0].countries").value(true))
                .andExpect(jsonPath("$.instruments[0].sectors").value(true))
                .andExpect(jsonPath("$.instruments[1].countries").value(false))
                .andExpect(jsonPath("$.instruments[1].sectors").value(false))
                .andExpect(jsonPath("$.instruments[2].assetClass").value("COMMODITY"))
                .andExpect(jsonPath("$.instruments[2].weight").value(0.15))
                .andExpect(jsonPath("$.instruments[2].countries").value(false))
                .andExpect(jsonPath("$.instruments[2].sectors").value(true))
                .andExpect(jsonPath("$.instruments[3].value").value(nullValue()))
                .andExpect(jsonPath("$.instruments[3].weight").value(nullValue()));
        assertDimensionsAddUp(report);

        // The other user sees only their own positions.
        other.get("/api/reports/exposure")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(15000.0))
                .andExpect(jsonPath("$.instruments[*].name").value(contains("World", "Others")))
                .andExpect(jsonPath("$.dimensions.COUNTRY.unclassified.value").value(3000.0));
    }

    @Test
    void exposureRoundsOntoTheLargestSlice() throws Exception {
        Api.User user = newUser();
        long broker = broker(user);
        Instrument thirds = instrument("Thirds", AssetClass.EQUITY);
        quote(thirds, "10.01");
        exposure(user, thirds, """
                {"key":"US","weight":33.33},{"key":"CA","weight":33.33},{"key":"FR","weight":33.34}""", "");
        buy(user, thirds, broker, "2026-12-01", "1", "10");

        // 10.01 split in thirds: 3.336..., 3.336..., 3.337... round to 3.34 each, one cent too many: it comes off FR,
        // the largest before rounding.
        ResultActions report = user.get("/api/reports/exposure")
                .andExpect(jsonPath("$.total").value(10.01))
                .andExpect(jsonPath("$.dimensions.COUNTRY.slices[*].key").value(contains("CA", "US", "FR")))
                .andExpect(jsonPath("$.dimensions.COUNTRY.slices[*].value").value(contains(3.34, 3.34, 3.33)))
                .andExpect(jsonPath("$.dimensions.REGION.slices[*].key").value(contains("NORTH_AMERICA", "EUROPE")))
                .andExpect(jsonPath("$.dimensions.REGION.slices[*].value").value(contains(6.67, 3.34)));
        assertDimensionsAddUp(report);
    }

    @Test
    void anEmptyPortfolioHasAnEmptyExposure() throws Exception {
        newUser()
                .get("/api/reports/exposure")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0.0))
                .andExpect(jsonPath("$.dimensions.COUNTRY.slices", empty()))
                .andExpect(jsonPath("$.dimensions.SECTOR.unclassified.value").value(0.0))
                .andExpect(jsonPath("$.instruments", empty()));
    }

    @Test
    void historyOverAMonthUsesClosesTradePricesAndSkipsDaysWithoutAValue() throws Exception {
        Api.User user = newUser();
        long broker = broker(user);
        Instrument held = instrument("Held", AssetClass.EQUITY);
        Instrument unquoted = instrument("Unquoted", AssetClass.EQUITY);
        close(held, "2026-11-19", "99");
        close(held, "2026-11-24", "110");
        close(held, "2026-12-01", "120");
        quote(held, "130");
        buy(user, held, broker, "2026-11-20", "10", "1000");
        buy(user, unquoted, null, "2026-12-10", "1", "50"); // no close, no quote, no cash account

        // Another user's trade of the same instrument is never counted.
        Api.User other = newUser();
        buy(other, held, broker(other), "2026-11-12", "1000", "100000");

        user.get("/api/reports/portfolio-history?range=1M")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-11-11"))
                .andExpect(jsonPath("$.to").value("2026-12-11"))
                .andExpect(jsonPath("$.interval").value("DAY"))
                // 2026-11-11 to 2026-12-10; today is left out: the unquoted position has no value.
                .andExpect(jsonPath("$.points", hasSize(30)))
                .andExpect(jsonPath("$.points[*].date", not(hasItem("2026-12-11"))))
                .andExpect(jsonPath("$.points[0].date").value("2026-11-11"))
                .andExpect(jsonPath("$.points[0].value").value(0.0))
                .andExpect(jsonPath("$.points[0].invested").value(0.0))
                .andExpect(jsonPath("$.points[0].estimated").value(false))
                .andExpect(jsonPath("$.points[1].value").value(0.0))
                // From the purchase, at the newest close up to that day.
                .andExpect(jsonPath("$.points[9].date").value("2026-11-20"))
                .andExpect(jsonPath("$.points[9].value").value(990.0))
                .andExpect(jsonPath("$.points[9].invested").value(1000.0))
                .andExpect(jsonPath("$.points[9].estimated").value(false))
                .andExpect(jsonPath("$.points[13].date").value("2026-11-24"))
                .andExpect(jsonPath("$.points[13].value").value(1100.0))
                .andExpect(jsonPath("$.points[20].date").value("2026-12-01"))
                .andExpect(jsonPath("$.points[20].value").value(1200.0))
                // The position without closes is valued at its trade price, so the day is estimated.
                .andExpect(jsonPath("$.points[29].date").value("2026-12-10"))
                .andExpect(jsonPath("$.points[29].value").value(1250.0))
                .andExpect(jsonPath("$.points[29].invested").value(1050.0))
                .andExpect(jsonPath("$.points[29].estimated").value(true));
    }

    @Test
    void historySinceTheFirstTradeSwitchesToWeeksPastFourHundredDays() throws Exception {
        Api.User user = newUser();
        long broker = broker(user);
        Instrument etf = instrument("Long held", AssetClass.EQUITY);
        quote(etf, "110");
        buy(user, etf, broker, "2025-06-02", "1", "100");

        // 2025-06-01 (a Sunday, the day before the first trade) to 2026-12-11: 559 days, ISO weeks 2025-W22 to
        // 2026-W50.
        user.get("/api/reports/portfolio-history?range=ALL")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2025-06-01"))
                .andExpect(jsonPath("$.to").value("2026-12-11"))
                .andExpect(jsonPath("$.interval").value("WEEK"))
                .andExpect(jsonPath("$.points", hasSize(81)))
                .andExpect(jsonPath("$.points[0].date").value("2025-06-01"))
                .andExpect(jsonPath("$.points[0].value").value(0.0))
                .andExpect(jsonPath("$.points[1].date").value("2025-06-08"))
                .andExpect(jsonPath("$.points[1].value").value(100.0))
                .andExpect(jsonPath("$.points[1].invested").value(100.0))
                .andExpect(jsonPath("$.points[1].estimated").value(true))
                .andExpect(jsonPath("$.points[79].date").value("2026-12-06"))
                .andExpect(jsonPath("$.points[80].date").value("2026-12-11"))
                .andExpect(jsonPath("$.points[80].value").value(110.0))
                .andExpect(jsonPath("$.points[80].estimated").value(false));

        // The default range is 1Y, daily.
        user.get("/api/reports/portfolio-history")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2025-12-11"))
                .andExpect(jsonPath("$.interval").value("DAY"))
                .andExpect(jsonPath("$.points", hasSize(366)));
        user.get("/api/reports/portfolio-history?range=ytd")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2025-12-31"))
                .andExpect(jsonPath("$.points", hasSize(346)));
        user.get("/api/reports/portfolio-history?range=3M")
                .andExpect(jsonPath("$.from").value("2026-09-11"))
                .andExpect(jsonPath("$.points[*].invested", everyItem(is(100.0))));
    }

    @Test
    void aWeekIsDailyFromSevenDaysAgo() throws Exception {
        Api.User user = newUser();
        Instrument etf = instrument("Week", AssetClass.EQUITY);
        close(etf, "2026-12-03", "100");
        close(etf, "2026-12-08", "105");
        quote(etf, "110");
        buy(user, etf, broker(user), "2026-11-20", "10", "1000");

        user.get("/api/reports/portfolio-history?range=1w")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-12-04"))
                .andExpect(jsonPath("$.to").value("2026-12-11"))
                .andExpect(jsonPath("$.interval").value("DAY"))
                .andExpect(jsonPath("$.points", hasSize(8)))
                .andExpect(jsonPath("$.points[0].date").value("2026-12-04"))
                .andExpect(jsonPath("$.points[0].at").value(nullValue()))
                .andExpect(jsonPath("$.points[0].value").value(1000.0))
                .andExpect(jsonPath("$.points[4].date").value("2026-12-08"))
                .andExpect(jsonPath("$.points[4].value").value(1050.0))
                .andExpect(jsonPath("$.points[7].date").value("2026-12-11"))
                .andExpect(jsonPath("$.points[7].value").value(1100.0))
                .andExpect(jsonPath("$.points[*].invested", everyItem(is(1000.0))));
    }

    @Test
    void aCustomRangeIsDailyUpToItsEndValuedByClosesBeforeToday() throws Exception {
        Api.User user = newUser();
        Instrument etf = instrument("Custom", AssetClass.EQUITY);
        close(etf, "2026-11-19", "99");
        close(etf, "2026-11-24", "110");
        close(etf, "2026-11-25", "111");
        quote(etf, "130");
        buy(user, etf, broker(user), "2026-11-20", "10", "1000");

        // range is ignored when from and to are given.
        user.get("/api/reports/portfolio-history?range=1D&from=2026-11-19&to=2026-11-25")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-11-19"))
                .andExpect(jsonPath("$.to").value("2026-11-25"))
                .andExpect(jsonPath("$.interval").value("DAY"))
                .andExpect(jsonPath("$.points", hasSize(7)))
                .andExpect(jsonPath("$.points[0].date").value("2026-11-19"))
                .andExpect(jsonPath("$.points[0].value").value(0.0))
                .andExpect(jsonPath("$.points[1].value").value(990.0))
                .andExpect(jsonPath("$.points[5].value").value(1100.0))
                // The end of a past day is its close, not the latest quote.
                .andExpect(jsonPath("$.points[6].date").value("2026-11-25"))
                .andExpect(jsonPath("$.points[6].value").value(1110.0))
                .andExpect(jsonPath("$.points[6].estimated").value(false))
                // The money put in on the 20th is not a gain.
                .andExpect(jsonPath("$.points[*].gain", contains(0.0, -10.0, -10.0, -10.0, -10.0, 100.0, 110.0)))
                .andExpect(jsonPath("$.points[0].returnOnInvested").value(nullValue()))
                .andExpect(jsonPath("$.points[1].returnOnInvested").value(-0.01))
                .andExpect(jsonPath("$.points[6].returnOnInvested").value(0.11))
                .andExpect(jsonPath("$.points[0].bought").value(0.0))
                .andExpect(jsonPath("$.points[6].bought").value(1000.0));

        // Ending today, the last point is the latest quote; a one-day range has one point.
        user.get("/api/reports/portfolio-history?from=2026-12-01&to=2026-12-11")
                .andExpect(jsonPath("$.points", hasSize(11)))
                .andExpect(jsonPath("$.points[10].date").value("2026-12-11"))
                .andExpect(jsonPath("$.points[10].value").value(1300.0))
                // From the close of the first day, whose value is the money put in.
                .andExpect(jsonPath("$.points[0].gain").value(0.0))
                .andExpect(jsonPath("$.points[10].gain").value(190.0))
                .andExpect(jsonPath("$.points[10].returnOnInvested").value(0.1712));
        user.get("/api/reports/portfolio-history?from=2026-11-24&to=2026-11-24")
                .andExpect(jsonPath("$.points", hasSize(1)))
                .andExpect(jsonPath("$.points[0].value").value(1100.0));
    }

    @Test
    void aCustomRangeSwitchesToWeeksPastFourHundredDays() throws Exception {
        Api.User user = newUser();
        Instrument etf = instrument("Custom long", AssetClass.EQUITY);
        quote(etf, "110");
        buy(user, etf, broker(user), "2025-06-02", "1", "100");

        // 2025-01-01 to 2026-02-04 is exactly 400 days: still daily.
        user.get("/api/reports/portfolio-history?from=2025-01-01&to=2026-02-04")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interval").value("DAY"))
                .andExpect(jsonPath("$.points", hasSize(400)));
        // One more day: ISO weeks 2025-W01 to 2026-W06, the last one ending on to (a Thursday).
        user.get("/api/reports/portfolio-history?from=2025-01-01&to=2026-02-05")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2025-01-01"))
                .andExpect(jsonPath("$.to").value("2026-02-05"))
                .andExpect(jsonPath("$.interval").value("WEEK"))
                .andExpect(jsonPath("$.points", hasSize(58)))
                .andExpect(jsonPath("$.points[0].date").value("2025-01-05"))
                .andExpect(jsonPath("$.points[0].value").value(0.0))
                .andExpect(jsonPath("$.points[57].date").value("2026-02-05"))
                .andExpect(jsonPath("$.points[57].value").value(100.0))
                .andExpect(jsonPath("$.points[57].estimated").value(true));
    }

    @Test
    void badCustomRangesAreRejected() throws Exception {
        Api.User user = newUser();
        for (String query : List.of(
                "from=2026-12-01", // to missing
                "to=2026-12-01", // from missing
                "range=1M&to=2026-12-01",
                "from=&to=2026-12-01",
                "from=2026-13-01&to=2026-12-01",
                "from=01/12/2026&to=2026-12-01",
                "from=2026-12-02&to=2026-12-01", // from after to
                "from=2026-12-01&to=2026-12-12", // to after today
                "from=1999-12-31&to=2000-01-10")) { // before 2000
            user.get("/api/reports/portfolio-history?" + query)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").exists());
        }
        user.get("/api/reports/portfolio-history?from=2000-01-01&to=2026-12-11").andExpect(status().isOk());
        user.get("/api/reports/portfolio-history?range=2D").andExpect(status().isBadRequest());
    }

    @Test
    void historyWithoutTradesIsEmptyAndUnknownRangesAreRejected() throws Exception {
        Api.User user = newUser();
        user.get("/api/reports/portfolio-history?range=ALL")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-12-11"))
                .andExpect(jsonPath("$.to").value("2026-12-11"))
                .andExpect(jsonPath("$.interval").value("DAY"))
                .andExpect(jsonPath("$.points", empty()));
        user.get("/api/reports/portfolio-history?range=1M").andExpect(jsonPath("$.points", empty()));
        user.get("/api/reports/portfolio-history?range=5Y").andExpect(status().isBadRequest());
        mvc.perform(get("/api/reports/portfolio-history")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/reports/exposure")).andExpect(status().isUnauthorized());
    }

    @Test
    void performanceAddsUpTheFeesOfTheUsersTrades() throws Exception {
        Api.User user = newUser();
        long broker = broker(user);
        Instrument etf = instrument("Fees ETF", AssetClass.EQUITY);
        Instrument unquoted = instrument("Fees unquoted", AssetClass.EQUITY);
        quote(etf, "110");
        trade(user, "BUY", etf, broker, "2026-10-01", "10", "1000", "2.50");
        trade(user, "BUY", etf, null, "2026-10-15", "5", "500", "1.00");
        trade(user, "SELL", etf, broker, "2026-11-02", "3", "400", "1.50");
        trade(user, "BUY", unquoted, broker, "2026-11-02", "1", "10", "0.75");
        Api.User other = newUser();
        trade(other, "BUY", etf, broker(other), "2026-10-01", "1", "100", "9.00");

        user.get("/api/reports/performance")
                .andExpect(status().isOk())
                // Like the gains, the total covers the instruments that have a value today.
                .andExpect(jsonPath("$.total.fees").value(5.0))
                .andExpect(
                        jsonPath("$.instruments[?(@.name == 'Fees ETF')].fees").value(contains(5.0)))
                .andExpect(jsonPath("$.instruments[?(@.name == 'Fees unquoted')].fees")
                        .value(contains(0.75)));
    }
}
