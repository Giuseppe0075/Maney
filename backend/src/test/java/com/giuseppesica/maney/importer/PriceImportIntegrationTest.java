package com.giuseppesica.maney.importer;

import static com.giuseppesica.maney.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.MarketDataUpserts;
import com.giuseppesica.maney.marketdata.model.MarketDataUpserts.KeyColumn;
import com.giuseppesica.maney.marketdata.model.PriceSource;
import com.giuseppesica.maney.marketdata.service.DailyClose;
import com.giuseppesica.maney.marketdata.service.MarketDataStore;
import com.giuseppesica.maney.marketdata.service.PriceKey;
import com.giuseppesica.maney.marketdata.service.Quote;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Manual price-history import, and the rule that the provider never overwrites an imported close. */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class PriceImportIntegrationTest {

    private static final LocalDate D1 = LocalDate.of(2024, 3, 27);
    private static final LocalDate D2 = LocalDate.of(2024, 3, 28);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentPriceDailyRepository dailyPrices;

    @Autowired
    private MarketDataUpserts upserts;

    @Autowired
    private MarketDataStore store;

    private Api.User user;
    private String isin;
    private long instrument;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        isin = TestIsins.next();
        instrument = createInstrument(isin);
    }

    private long createInstrument(String isin) throws Exception {
        return id(user.post("/api/instruments", """
                        {"isin":"%s","name":"Fund %s","symbol":null,"currency":"EUR","assetClass":"EQUITY"}""".formatted(isin, isin)).andExpect(status().isCreated()));
    }

    private Map<LocalDate, InstrumentPriceDaily> stored(long instrumentId) {
        return dailyPrices.findByInstrumentIdOrderByPriceDateAsc(instrumentId).stream()
                .collect(Collectors.toMap(InstrumentPriceDaily::getPriceDate, p -> p));
    }

    private void providerClose(LocalDate date, String close) {
        upserts.upsertDailyPrices(
                List.of(new InstrumentPriceDaily(instrument, date, new BigDecimal(close), "EUR")),
                KeyColumn.ISIN,
                isin);
    }

    @Test
    void aDryRunReportsAndSavesNothing() throws Exception {
        String csv = "isin;date;close;currency\n"
                + isin + ";27/03/2024;85,5;\n"
                + isin + ";28/03/2024;86,25;USD\n"
                + isin + ";2024-04-02;87;\n";

        user.postCsv("/api/import/prices", csv)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.rowsRead").value(3))
                .andExpect(jsonPath("$.inserted").value(3))
                .andExpect(jsonPath("$.replaced").value(0))
                .andExpect(jsonPath("$.skipped").value(0))
                .andExpect(jsonPath("$.errors", hasSize(0)))
                // A close in another currency than the instrument's is allowed, with a warning.
                .andExpect(jsonPath("$.warnings", hasSize(1)))
                .andExpect(jsonPath("$.warnings[0].row").value(3))
                .andExpect(jsonPath("$.instruments", hasSize(1)))
                .andExpect(jsonPath("$.instruments[0].isin").value(isin))
                .andExpect(jsonPath("$.instruments[0].name").value("Fund " + isin))
                .andExpect(jsonPath("$.instruments[0].from").value("2024-03-27"))
                .andExpect(jsonPath("$.instruments[0].to").value("2024-04-02"))
                .andExpect(jsonPath("$.instruments[0].rows").value(3));

        assertThat(stored(instrument)).isEmpty();
    }

    @Test
    void importsManualClosesReplacingProviderOnesAndKeepsImportedOnesUnlessOverwrite() throws Exception {
        providerClose(D1, "10");

        user.postCsv(
                        "/api/import/prices?dryRun=false",
                        "isin,date,close\n" + isin + ",2024-03-27,85.5\n" + isin + ",2024-03-28,86.123456\n")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.inserted").value(1))
                .andExpect(jsonPath("$.replaced").value(1))
                .andExpect(jsonPath("$.skipped").value(0));
        Map<LocalDate, InstrumentPriceDaily> prices = stored(instrument);
        assertThat(prices).containsOnlyKeys(D1, D2);
        assertThat(prices.get(D1).getClose()).isEqualByComparingTo("85.5");
        assertThat(prices.get(D1).getSource()).isEqualTo(PriceSource.MANUAL);
        assertThat(prices.get(D2).getClose()).isEqualByComparingTo("86.123456");
        assertThat(prices.get(D2).getCurrency()).isEqualTo("EUR");

        String again = "isin,date,close\n" + isin + ",2024-03-27,90\n" + isin + ",2024-03-28,91\n";
        user.postCsv("/api/import/prices?dryRun=false", again)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inserted").value(0))
                .andExpect(jsonPath("$.replaced").value(0))
                .andExpect(jsonPath("$.skipped").value(2));
        assertThat(stored(instrument).get(D1).getClose()).isEqualByComparingTo("85.5");

        user.postCsv("/api/import/prices?dryRun=false&overwrite=true", again)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replaced").value(2))
                .andExpect(jsonPath("$.skipped").value(0));
        assertThat(stored(instrument).get(D1).getClose()).isEqualByComparingTo("90");
        assertThat(stored(instrument).get(D2).getClose()).isEqualByComparingTo("91");
    }

    @Test
    void badRowsAreReportedAndBlockTheWholeImport() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Rome"));
        String csv = "isin,date,close\n"
                + isin + ",2024-03-27,85\n"
                + isin + "," + today + ",86\n"
                + isin + "," + today.plusDays(1) + ",87\n"
                + TestIsins.next() + ",2024-03-27,1\n"
                + isin + ",27/03/2024,88\n"
                + isin + ",2024-03-28,0\n";

        user.postCsv("/api/import/prices", csv)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rowsRead").value(6))
                .andExpect(jsonPath("$.inserted").value(1))
                .andExpect(jsonPath("$.errors", hasSize(5)))
                .andExpect(jsonPath("$.errors[0].row").value(3))
                .andExpect(jsonPath("$.errors[0].message", containsString("not a past day")))
                .andExpect(jsonPath("$.errors[1].row").value(4))
                .andExpect(jsonPath("$.errors[2].row").value(5))
                .andExpect(jsonPath("$.errors[2].message", containsString("No instrument")))
                .andExpect(jsonPath("$.errors[3].row").value(6))
                .andExpect(jsonPath("$.errors[3].message", containsString("previous row")))
                .andExpect(jsonPath("$.errors[4].row").value(7));

        user.postCsv("/api/import/prices?dryRun=false", csv).andExpect(status().isBadRequest());
        assertThat(stored(instrument)).isEmpty();
    }

    @Test
    void theFileMustHaveTheHeader() throws Exception {
        user.postCsv("/api/import/prices", isin + ",2024-03-27,85\n").andExpect(status().isBadRequest());
        user.postCsv("/api/import/prices", "").andExpect(status().isBadRequest());
    }

    @Test
    void theUserMustBeLoggedIn() throws Exception {
        Cookie token = mvc.perform(MockMvcRequestBuilders.get("/api/csrf"))
                .andReturn()
                .getResponse()
                .getCookie("XSRF-TOKEN");
        assertThat(token).isNotNull();
        mvc.perform(MockMvcRequestBuilders.post("/api/import/prices?dryRun=false")
                        .contentType("text/csv")
                        .content("isin,date,close\n" + isin + ",2024-03-27,85\n")
                        .cookie(token)
                        .header("X-XSRF-TOKEN", token.getValue()))
                .andExpect(status().isUnauthorized());
        assertThat(stored(instrument)).isEmpty();
    }

    @Test
    void theProviderNeverOverwritesManualOrSheetCloses() throws Exception {
        LocalDate d3 = LocalDate.of(2024, 3, 29);
        user.postCsv("/api/import/prices?dryRun=false", "isin,date,close\n" + isin + ",2024-03-27,85\n")
                .andExpect(status().isOk());
        InstrumentPriceDaily sheet = new InstrumentPriceDaily(instrument, D2, new BigDecimal("86"), "EUR");
        sheet.setSource(PriceSource.SHEET);
        upserts.upsertImportedCloses(List.of(sheet), Set.of(PriceSource.PROVIDER));
        providerClose(d3, "1");

        // Backfill (history) and catch-up closes (earlier closes of a quote) go through the guarded upsert.
        List<DailyClose> history = List.of(
                new DailyClose(D1, new BigDecimal("50"), "EUR"),
                new DailyClose(D2, new BigDecimal("51"), "EUR"),
                new DailyClose(d3, new BigDecimal("52"), "EUR"));
        assertThat(store.saveHistory(instrument, PriceKey.ISIN, isin, history, Instant.now()))
                .isTrue();
        assertThat(store.saveQuote(
                        instrument,
                        PriceKey.ISIN,
                        isin,
                        new Quote(
                                isin,
                                new BigDecimal("60"),
                                "EUR",
                                null,
                                Instant.parse("2024-04-02T10:00:00Z"),
                                null,
                                List.of(
                                        new DailyClose(D1, new BigDecimal("40"), "EUR"),
                                        new DailyClose(D2, new BigDecimal("41"), "EUR"))),
                        "test",
                        Instant.now(),
                        ZoneId.of("Europe/Rome")))
                .isTrue();

        Map<LocalDate, InstrumentPriceDaily> prices = stored(instrument);
        assertThat(prices.get(D1).getClose()).isEqualByComparingTo("85");
        assertThat(prices.get(D1).getSource()).isEqualTo(PriceSource.MANUAL);
        assertThat(prices.get(D2).getClose()).isEqualByComparingTo("86");
        assertThat(prices.get(D2).getSource()).isEqualTo(PriceSource.SHEET);
        // Provider rows are still updated by the provider.
        assertThat(prices.get(d3).getClose()).isEqualByComparingTo("52");
        assertThat(prices.get(d3).getSource()).isEqualTo(PriceSource.PROVIDER);
        assertThat(prices.get(LocalDate.of(2024, 4, 2)).getSource()).isEqualTo(PriceSource.PROVIDER);
    }
}
