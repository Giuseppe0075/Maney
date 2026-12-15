package com.giuseppesica.maney.reporting;

import static com.giuseppesica.maney.support.Api.id;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.FxRate;
import com.giuseppesica.maney.marketdata.model.FxRateRepository;
import com.giuseppesica.maney.marketdata.model.Instrument;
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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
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
 * The day change of a quote in another currency (docs/phase-3-investments.md, "Day change"): the previous close is
 * converted at the ECB rate of its own day, and the holdings, the 1D performance and the 1D chart agree. The clock is
 * Monday 2026-12-14 16:00 in Rome, so the previous close is Friday's; market data is off and quotes and rates are seeded
 * with the repositories.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, DayChangeFxIntegrationTest.FixedClock.class})
class DayChangeFxIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-14T15:00:00Z");
    private static final String QUOTED_AT = "2026-12-14T14:00:00Z";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentRepository instruments;

    @Autowired
    private InstrumentQuoteRepository quotes;

    @Autowired
    private FxRateRepository fxRates;

    @Autowired
    private InstrumentPriceDailyRepository dailyPrices;

    private void close(Instrument instrument, String date, String close, String currency) {
        dailyPrices.save(
                new InstrumentPriceDaily(instrument.getId(), LocalDate.parse(date), new BigDecimal(close), currency));
    }

    private Instrument quoted(String name, String currency, String price, String previousClose) {
        Instrument instrument = instruments.save(new Instrument(TestIsins.next(), name, currency, AssetClass.EQUITY));
        InstrumentQuote quote = new InstrumentQuote(instrument.getId());
        quote.setPrice(new BigDecimal(price));
        quote.setCurrency(currency);
        quote.setPreviousClose(previousClose == null ? null : new BigDecimal(previousClose));
        quote.setQuotedAt(Instant.parse(QUOTED_AT));
        quote.setFetchedAt(Instant.parse(QUOTED_AT).plusSeconds(30));
        quote.setSource("test");
        quotes.save(quote);
        return instrument;
    }

    @Test
    void thePreviousCloseConvertsAtTheRateOfItsOwnDay() throws Exception {
        // GBP per EUR: Friday 0.80, Monday 0.85 (the pound fell against the euro).
        fxRates.save(new FxRate(LocalDate.parse("2026-12-11"), "GBP", new BigDecimal("0.80")));
        fxRates.save(new FxRate(LocalDate.parse("2026-12-14"), "GBP", new BigDecimal("0.85")));
        Instrument euro = quoted("A Euro", "EUR", "105", "100");
        Instrument pound = quoted("B Pound", "GBP", "80", "79");
        Api.User user = new Api(mvc).newUser();
        long broker = id(user.post("/api/accounts", """
                        {"name":"Broker","type":"BROKER","currency":"EUR"}""").andExpect(status().isCreated()));
        for (Instrument instrument : new Instrument[] {euro, pound}) {
            user.linkInstrument(instrument.getIsin());
            user.post("/api/trades", """
                            {"date":"2026-12-01","side":"BUY","instrumentId":%d,"accountId":%d,"quantity":10,"amount":900}""".formatted(instrument.getId(), broker)).andExpect(status().isCreated());
        }

        // Pound: 10 × 80 / 0.85 = 941.18 now, 10 × 79 / 0.80 = 987.50 at Friday's close. The price rose 1.27% in GBP,
        // but in EUR the position lost 46.32 (-4.69%). The euro position is unchanged: +50, +5%.
        user.get("/api/holdings")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positions[*].marketValue", contains(1050.00, 941.18)))
                .andExpect(jsonPath("$.positions[*].dayChange", contains(50.00, -46.32)))
                .andExpect(jsonPath("$.positions[*].dayChangePct", contains(5.00, -4.69)))
                .andExpect(jsonPath("$.totals.dayChange").value(3.68));

        // The 1D period starts at the same previous-close values, so its gain is the day change.
        user.get("/api/reports/performance")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instruments[0].periods['1D'].from").value("2026-12-11"))
                .andExpect(jsonPath("$.instruments[0].periods['1D'].startValue").value(1000.00))
                .andExpect(jsonPath("$.instruments[0].periods['1D'].gain").value(50.00))
                .andExpect(jsonPath("$.instruments[1].periods['1D'].startValue").value(987.50))
                .andExpect(jsonPath("$.instruments[1].periods['1D'].endValue").value(941.18))
                .andExpect(jsonPath("$.instruments[1].periods['1D'].gain").value(-46.32))
                .andExpect(jsonPath("$.total.periods['1D'].startValue").value(1987.50))
                .andExpect(jsonPath("$.total.periods['1D'].gain").value(3.68));

        // The 1D chart opens at the previous closes and ends at the holdings' value.
        user.get("/api/reports/portfolio-history?range=1D")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-12-14"))
                .andExpect(jsonPath("$.points[*].at", contains("2026-12-14T07:00:00Z", QUOTED_AT)))
                .andExpect(jsonPath("$.points[*].value", contains(1987.50, 1991.18)));
    }

    @Test
    void withoutAPreviousCloseTheDayChangeStartsAtTheLastStoredCloseBeforeTheQuote() throws Exception {
        // As Deutsche Börse fallback quotes: no previous close. The newest stored close before Monday is Friday's,
        // 79 GBP (another listing's currency), converted at Friday's rate: 98.75 EUR. Monday's own close is not before
        // the quote's day and Thursday's is older.
        fxRates.save(new FxRate(LocalDate.parse("2026-12-11"), "GBP", new BigDecimal("0.80")));
        fxRates.save(new FxRate(LocalDate.parse("2026-12-14"), "GBP", new BigDecimal("0.85")));
        Instrument noPrevious = quoted("Fallback quote", "EUR", "100", null);
        close(noPrevious, "2026-12-10", "70", "GBP");
        close(noPrevious, "2026-12-11", "79", "GBP");
        close(noPrevious, "2026-12-14", "200", "EUR");
        Api.User user = new Api(mvc).newUser();
        long broker = id(user.post("/api/accounts", """
                        {"name":"Broker","type":"BROKER","currency":"EUR"}""").andExpect(status().isCreated()));
        user.linkInstrument(noPrevious.getIsin());
        user.post("/api/trades", """
                        {"date":"2026-12-01","side":"BUY","instrumentId":%d,"accountId":%d,"quantity":10,"amount":900}""".formatted(noPrevious.getId(), broker)).andExpect(status().isCreated());

        // 1000.00 now, 987.50 at the previous close: the tile, the 1D performance and the 1D chart agree on +12.50.
        user.get("/api/holdings")
                .andExpect(jsonPath("$.positions[0].marketValue").value(1000.00))
                .andExpect(jsonPath("$.positions[0].dayChange").value(12.50))
                .andExpect(jsonPath("$.positions[0].dayChangePct").value(1.27))
                .andExpect(jsonPath("$.totals.dayChange").value(12.50));
        user.get("/api/reports/performance")
                .andExpect(jsonPath("$.instruments[0].periods['1D'].from").value("2026-12-11"))
                .andExpect(jsonPath("$.instruments[0].periods['1D'].startValue").value(987.50))
                .andExpect(jsonPath("$.instruments[0].periods['1D'].gain").value(12.50))
                .andExpect(jsonPath("$.total.periods['1D'].gain").value(12.50));
        user.get("/api/reports/portfolio-history?range=1D")
                .andExpect(jsonPath("$.points[*].at", contains("2026-12-14T07:00:00Z", QUOTED_AT)))
                .andExpect(jsonPath("$.points[*].value", contains(987.50, 1000.00)));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }
}
