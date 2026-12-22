package com.giuseppesica.maney.reporting;

import static com.giuseppesica.maney.support.Api.id;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuote;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteIntraday;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteIntradayRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The points within a day of {@code GET /reports/portfolio-history}, 1D above all, (docs/phase-7-analysis.md) against a real Postgres, with
 * market data off: latest quotes, intraday quotes and closes are seeded with the repositories, and each test sets the
 * clock. Rome is UTC+1 in December, so the market opens at 07:00Z.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, IntradayHistoryIntegrationTest.TestClock.class})
class IntradayHistoryIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SettableClock clock;

    @Autowired
    private InstrumentRepository instruments;

    @Autowired
    private InstrumentQuoteRepository quotes;

    @Autowired
    private InstrumentQuoteIntradayRepository intradayQuotes;

    @Autowired
    private InstrumentPriceDailyRepository dailyPrices;

    private Api.User newUser() throws Exception {
        return new Api(mvc).newUser();
    }

    private Instrument instrument(String name) {
        return instruments.save(new Instrument(TestIsins.next(), name, "EUR", AssetClass.EQUITY));
    }

    private void quote(Instrument instrument, String price, String previousClose, String quotedAt) {
        InstrumentQuote quote = new InstrumentQuote(instrument.getId());
        quote.setPrice(new BigDecimal(price));
        quote.setCurrency("EUR");
        quote.setPreviousClose(previousClose == null ? null : new BigDecimal(previousClose));
        quote.setQuotedAt(Instant.parse(quotedAt));
        quote.setFetchedAt(Instant.parse(quotedAt).plusSeconds(30));
        quote.setSource("test");
        quotes.save(quote);
    }

    private void intraday(Instrument instrument, String quotedAt, String price) {
        InstrumentQuoteIntraday row = new InstrumentQuoteIntraday();
        row.setInstrumentId(instrument.getId());
        row.setQuotedAt(Instant.parse(quotedAt));
        row.setPrice(new BigDecimal(price));
        row.setCurrency("EUR");
        intradayQuotes.save(row);
    }

    private void close(Instrument instrument, String date, String close) {
        dailyPrices.save(
                new InstrumentPriceDaily(instrument.getId(), LocalDate.parse(date), new BigDecimal(close), "EUR"));
    }

    private void buy(Api.User owner, Instrument instrument, long account, String date, String qty, String amount)
            throws Exception {
        owner.linkInstrument(instrument.getIsin());
        owner.post("/api/trades", """
                        {"date":"%s","side":"BUY","instrumentId":%d,"accountId":%d,"quantity":%s,"amount":%s,"fees":0}""".formatted(date, instrument.getId(), account, qty, amount))
                .andExpect(status().isCreated());
    }

    private long broker(Api.User owner) throws Exception {
        long account = id(owner.post("/api/accounts", """
                        {"name":"Broker","type":"BROKER","currency":"EUR"}""").andExpect(status().isCreated()));
        owner.post("/api/accounts/" + account + "/balance", """
                        {"balance":100000,"date":"2025-01-01"}""").andExpect(status().isOk());
        return account;
    }

    @Test
    void aTradingDayFollowsTheIntradayQuotesFromTheBasePricesToTheLatestQuotes() throws Exception {
        clock.set("2026-12-11T17:00:00Z"); // Friday 18:00 in Rome
        Api.User user = newUser();
        long broker = broker(user);
        // A: its latest quote has no previous close, so it starts at the last close before the day.
        Instrument a = instrument("A");
        close(a, "2026-12-10", "100");
        intraday(a, "2026-12-11T07:30:00Z", "101");
        intraday(a, "2026-12-11T07:33:00Z", "102");
        intraday(a, "2026-12-11T08:00:00Z", "103");
        intraday(a, "2026-12-11T16:00:00Z", "104");
        quote(a, "104", null, "2026-12-11T16:00:00Z");
        // B: starts at its latest quote's previous close (not at the close stored for Thursday).
        Instrument b = instrument("B");
        close(b, "2026-12-10", "90");
        intraday(b, "2026-12-11T07:34:00Z", "98");
        intraday(b, "2026-12-11T09:00:00Z", "97");
        intraday(b, "2026-12-11T15:58:00Z", "96");
        quote(b, "96", "100", "2026-12-11T15:58:00Z");
        // C did not trade on Friday: no intraday quotes, it stays at Thursday's latest quote all day.
        Instrument c = instrument("C");
        intraday(c, "2026-12-10T16:00:00Z", "49");
        quote(c, "50", "48", "2026-12-10T16:00:00Z");
        buy(user, a, broker, "2026-12-01", "10", "1000");
        buy(user, b, broker, "2026-12-02", "5", "500");
        buy(user, c, broker, "2026-12-03", "2", "200");

        // Another user's position in A never shows.
        Api.User other = newUser();
        buy(other, a, broker(other), "2026-12-01", "1000", "100000");

        user.get("/api/reports/portfolio-history?range=1d")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-12-11"))
                .andExpect(jsonPath("$.to").value("2026-12-11"))
                .andExpect(jsonPath("$.interval").value("INTRADAY"))
                // The whole trading day, 8:00 to 22:00 in Rome, though it is 18:00.
                .andExpect(jsonPath("$.session.opensAt").value("2026-12-11T07:00:00Z"))
                .andExpect(jsonPath("$.session.closesAt").value("2026-12-11T21:00:00Z"))
                // The open; 07:30 and 07:33 fall in 07:34's bucket; 08:00; 09:00; 15:58; the latest quotes.
                .andExpect(jsonPath(
                        "$.points[*].at",
                        contains(
                                "2026-12-11T07:00:00Z",
                                "2026-12-11T07:34:00Z",
                                "2026-12-11T08:00:00Z",
                                "2026-12-11T09:00:00Z",
                                "2026-12-11T15:58:00Z",
                                "2026-12-11T16:00:00Z")))
                .andExpect(jsonPath("$.points[*].value", contains(1600.0, 1610.0, 1620.0, 1615.0, 1610.0, 1620.0)))
                .andExpect(jsonPath("$.points[*].gain", contains(0.0, 10.0, 20.0, 15.0, 10.0, 20.0)))
                .andExpect(jsonPath("$.points[5].returnOnInvested").value(0.0125))
                .andExpect(jsonPath("$.points[*].date", everyItem(is("2026-12-11"))))
                .andExpect(jsonPath("$.points[*].invested", everyItem(is(1700.0))))
                .andExpect(jsonPath("$.points[*].estimated", everyItem(is(false))));

        // The last point is the value at the latest quotes, as today's point of the daily ranges.
        user.get("/api/reports/portfolio-history?range=1W")
                .andExpect(jsonPath("$.session").value(nullValue()))
                .andExpect(jsonPath("$.points[-1].date").value("2026-12-11"))
                .andExpect(jsonPath("$.points[-1].at").value("2026-12-11T16:00:00Z"))
                .andExpect(jsonPath("$.points[-1].value").value(1620.0));

        // Only A's quote times make points for them: 07:33 (07:30's bucket), 08:00, then the latest quote.
        other.get("/api/reports/portfolio-history?range=1D")
                .andExpect(jsonPath("$.points[*].value", contains(100000.0, 102000.0, 103000.0, 104000.0)))
                .andExpect(jsonPath("$.points[*].invested", everyItem(is(100000.0))));
    }

    @Test
    void aWeekFollowsTheHoursOfTheDaysWithStoredQuotesAndAMonthEveryThree() throws Exception {
        clock.set("2026-12-11T12:00:00Z"); // Friday 13:00 in Rome
        Api.User user = newUser();
        long broker = broker(user);
        Instrument a = instrument("A by the hour");
        close(a, "2026-12-08", "100");
        close(a, "2026-12-09", "101");
        close(a, "2026-12-10", "106");
        intraday(a, "2026-12-09T21:30:00Z", "99"); // after Wednesday's close: neither a point nor Thursday's price
        intraday(a, "2026-12-10T07:20:00Z", "102");
        intraday(a, "2026-12-10T07:40:00Z", "103"); // the last one of the first hour
        intraday(a, "2026-12-10T10:15:00Z", "104"); // nothing from 9 to 11: no points for those hours
        intraday(a, "2026-12-10T20:30:00Z", "105"); // in the hour that ends with the close
        intraday(a, "2026-12-11T07:15:00Z", "107");
        intraday(a, "2026-12-11T10:30:00Z", "108");
        quote(a, "108", "106", "2026-12-11T10:30:00Z");
        // B: bought on Thursday, with no quotes during the day, so it stays at Wednesday's close until Thursday's.
        Instrument b = instrument("B at the close");
        close(b, "2026-12-09", "50");
        close(b, "2026-12-10", "52");
        quote(b, "52", null, "2026-12-10T16:00:00Z");
        buy(user, a, broker, "2026-12-01", "10", "1000");
        buy(user, b, broker, "2026-12-10", "2", "100");
        Api.User other = newUser();
        buy(other, b, broker(other), "2026-12-01", "1", "50");

        user.get("/api/reports/portfolio-history?range=1W")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interval").value("DAY"))
                // Six days with their end only, Friday to Wednesday, then the hours.
                .andExpect(jsonPath("$.points[5].date").value("2026-12-09"))
                .andExpect(jsonPath("$.points[5].at").value(nullValue()))
                .andExpect(jsonPath("$.points[5].value").value(1010.0))
                .andExpect(jsonPath(
                        "$.points[6:].at",
                        contains(
                                "2026-12-10T08:00:00Z",
                                "2026-12-10T11:00:00Z",
                                null,
                                "2026-12-11T08:00:00Z",
                                "2026-12-11T10:30:00Z")))
                .andExpect(jsonPath("$.points[6:].value", contains(1130.0, 1140.0, 1164.0, 1174.0, 1184.0)))
                .andExpect(jsonPath("$.points[6:].invested", everyItem(is(1100.0))))
                // 100 was put in on Thursday: from 1000 on the first day.
                .andExpect(jsonPath("$.points[6:].gain", contains(30.0, 40.0, 64.0, 74.0, 84.0)));

        // Every three hours from the open: 11, 14, 17 and 20 in Rome.
        user.get("/api/reports/portfolio-history?range=1M")
                .andExpect(jsonPath(
                        "$.points[-5:].at",
                        contains(
                                "2026-12-10T10:00:00Z",
                                "2026-12-10T13:00:00Z",
                                null,
                                "2026-12-11T10:00:00Z",
                                "2026-12-11T10:30:00Z")))
                .andExpect(jsonPath("$.points[-5:].value", contains(1130.0, 1140.0, 1164.0, 1174.0, 1184.0)));
        // Longer ranges, and someone without the quoted instrument, have the end of each day only.
        user.get("/api/reports/portfolio-history?range=3M")
                .andExpect(jsonPath("$.points[*].at", everyItem(nullValue())));
        other.get("/api/reports/portfolio-history?range=1W")
                .andExpect(jsonPath("$.points", hasSize(8)))
                .andExpect(jsonPath("$.points[*].at", everyItem(nullValue())));
    }

    @Test
    void theHoursKeepTheirTimeAcrossTheChangeToWinterTime() throws Exception {
        clock.set("2026-10-27T12:00:00Z"); // Tuesday; the clocks went back on Sunday the 25th
        Api.User user = newUser();
        Instrument a = instrument("Across winter time");
        close(a, "2026-10-19", "100");
        intraday(a, "2026-10-23T07:30:00Z", "101"); // 9:30 in summer time
        intraday(a, "2026-10-26T08:30:00Z", "102"); // 9:30 in winter time
        quote(a, "103", "102", "2026-10-26T16:00:00Z");
        buy(user, a, broker(user), "2026-10-19", "1", "100");

        user.get("/api/reports/portfolio-history?range=1W")
                .andExpect(jsonPath(
                        "$.points[?(@.at != null)].at", contains("2026-10-23T08:00:00Z", "2026-10-26T09:00:00Z")))
                .andExpect(jsonPath("$.points[?(@.at != null)].value", contains(101.0, 102.0)));
    }

    @Test
    void theDaysTradesAreMoneyPutInOrTakenOutNotGains() throws Exception {
        clock.set("2026-12-11T17:00:00Z");
        Api.User user = newUser();
        long broker = broker(user);
        Instrument held = instrument("Held, then more");
        quote(held, "104", "100", "2026-12-11T16:00:00Z");
        Instrument soldOff = instrument("Sold off");
        quote(soldOff, "51", "50", "2026-12-11T16:00:00Z");
        buy(user, held, broker, "2026-12-01", "10", "1000");
        buy(user, soldOff, broker, "2026-12-01", "2", "90");
        buy(user, held, broker, "2026-12-11", "5", "505");
        user.post("/api/trades", """
                        {"date":"2026-12-11","side":"SELL","instrumentId":%d,"accountId":%d,"quantity":2,"amount":102,"fees":0,"taxes":0}""".formatted(soldOff.getId(), broker)).andExpect(status().isCreated());

        // From 1100 (10 at 100, 2 at 50): 15 at 104 = 1560, 505 put in and 102 taken out.
        user.get("/api/reports/portfolio-history?range=1D")
                .andExpect(jsonPath("$.points[*].value", contains(1500.0, 1560.0)))
                .andExpect(jsonPath("$.points[*].gain", contains(-3.0, 57.0)))
                .andExpect(jsonPath("$.points[1].returnOnInvested").value(0.0355))
                .andExpect(jsonPath("$.points[1].bought").value(505.0));
        user.get("/api/reports/performance")
                .andExpect(jsonPath("$.total.periods['1D'].gain").value(57.0))
                .andExpect(jsonPath("$.total.periods['1D'].returnOnInvested").value(0.0355));
    }

    @Test
    void onTheWeekendTheSessionIsFridaysWithThePositionsHeldThen() throws Exception {
        clock.set("2026-12-13T11:00:00Z"); // Sunday 12:00 in Rome
        Api.User user = newUser();
        long broker = broker(user);
        Instrument held = instrument("Held since November");
        intraday(held, "2026-12-10T12:00:00Z", "18"); // Thursday: not part of Friday's session
        intraday(held, "2026-12-11T10:00:00Z", "19.5");
        intraday(held, "2026-12-11T16:30:00Z", "20");
        quote(held, "20", "19", "2026-12-11T16:30:00Z");
        // Bought on Saturday: held today, not at the end of Friday.
        Instrument boughtSaturday = instrument("Bought on Saturday");
        intraday(boughtSaturday, "2026-12-11T12:00:00Z", "7");
        quote(boughtSaturday, "7", "6", "2026-12-11T12:00:00Z");
        buy(user, held, broker, "2026-11-02", "10", "150");
        buy(user, boughtSaturday, broker, "2026-12-12", "3", "21");

        user.get("/api/reports/portfolio-history?range=1D")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-12-11"))
                .andExpect(jsonPath("$.to").value("2026-12-11"))
                .andExpect(jsonPath("$.interval").value("INTRADAY"))
                .andExpect(jsonPath(
                        "$.points[*].at",
                        contains("2026-12-11T07:00:00Z", "2026-12-11T10:00:00Z", "2026-12-11T16:30:00Z")))
                .andExpect(jsonPath("$.points[*].value", contains(190.0, 195.0, 200.0)))
                .andExpect(jsonPath("$.points[*].invested", everyItem(is(150.0))));
    }

    @Test
    void withoutTradesOrQuotesTheDayIsTodayWithNoPoints() throws Exception {
        clock.set("2026-12-13T11:00:00Z");
        newUser()
                .get("/api/reports/portfolio-history?range=1D")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-12-13"))
                .andExpect(jsonPath("$.to").value("2026-12-13"))
                .andExpect(jsonPath("$.interval").value("INTRADAY"))
                .andExpect(jsonPath("$.points", empty()));

        Api.User user = newUser();
        buy(user, instrument("Never quoted"), broker(user), "2026-12-01", "1", "10");
        user.get("/api/reports/portfolio-history?range=1D")
                .andExpect(jsonPath("$.from").value("2026-12-13"))
                .andExpect(jsonPath("$.points", hasSize(0)));
    }

    /** A clock each test sets; the application reads it in UTC like the real one. */
    static class SettableClock extends Clock {

        private volatile Instant now = Instant.parse("2026-12-11T11:00:00Z");

        void set(String instant) {
            now = Instant.parse(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestClock {

        @Bean
        @Primary
        SettableClock settableClock() {
            return new SettableClock();
        }
    }
}
