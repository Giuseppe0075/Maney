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
import com.giuseppesica.maney.reporting.model.NetWorthReference;
import com.giuseppesica.maney.reporting.model.NetWorthReferenceRepository;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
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

/** Imports a small, made-up copy of the sheet's "Storico Patrimonio" tab on top of trades seeded through the API. */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class NetWorthImportIntegrationTest {

    private static final LocalDate JAN = LocalDate.of(2024, 1, 31);
    private static final LocalDate FEB = LocalDate.of(2024, 2, 29);
    private static final LocalDate MAR = LocalDate.of(2024, 3, 31);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentPriceDailyRepository dailyPrices;

    @Autowired
    private NetWorthReferenceRepository references;

    @Autowired
    private MarketDataUpserts upserts;

    private Api.User user;
    private long userId;
    private String worldIsin;
    private String goldIsin;
    private String worldName;
    private String goldName;
    private long world;
    private long gold;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        userId = ((Number) Api.read(user.get("/api/user/me"), "$.id")).longValue();
        worldIsin = TestIsins.next();
        goldIsin = TestIsins.next();
        worldName = "iShares Core MSCI World " + worldIsin;
        goldName = "iShares Physical Gold " + goldIsin;
        world = instrument(worldIsin, worldName);
        gold = instrument(goldIsin, goldName);

        long bank = account("Bank", "CHECKING");
        long broker = account("Broker", "BROKER");
        balance(bank, "1000.00");
        balance(broker, "3000.00");
        trade(world, broker, "2024-01-15", "BUY", "10", "1000");
        trade(world, broker, "2024-02-10", "BUY", "10", "1100");
        trade(gold, broker, "2024-02-20", "BUY", "2", "100");
        trade(world, broker, "2024-03-05", "SELL", "5", "600");
    }

    /**
     * Liquidity in Maney at each month end: January 1000 + 3000 − 1000 = 3000; February 3000 − 1100 − 100 = 1800; March
     * 1800 + 600 = 2400 (the sheet says 2300).
     */
    private String sheet(String januaryWorld) {
        YearMonth now = YearMonth.now(ZoneId.of("Europe/Rome"));
        String current = "%02d/%d".formatted(now.getMonthValue(), now.getYear());
        return "Date,Liquidity," + worldName.toUpperCase() + "," + goldName + ",Unused Fund,Investment Valu,Invested,"
                + "Gains,Total\n"
                + "01/2024,\"€ 3.000,00\",\"" + januaryWorld + "\",\"€ 5,00\",\"€ 0,00\",\"€ 1.055,00\","
                + "\"€ 1.000,00\",\"€ 55,00\",\"€ 4.055,00\"\n"
                + "02/2024,\"€ 1.800,00\",\"€ 2.200,00\",\"€ 110,00\",\"€ 0,00\",\"€ 2.310,00\",\"€ 2.200,00\","
                + "\"€ 110,00\",\"€ 4.110,00\"\n"
                + "03/2024,\"€ 2.300,00\",\"€ 1.725,00\",\"€ 120,00\",\"€ 0,00\",\"€ 1.845,00\",\"€ 1.750,00\","
                + "\"€ 95,00\",\"€ 4.145,00\"\n"
                + current
                + ",\"€ 9,00\",\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"-€ 3,00\",\"€ 9,00\"\n";
    }

    @Test
    void importsReferencesAndSheetClosesAndReimportReplacesThem() throws Exception {
        // A provider close is replaced by the sheet's; a manual one is kept.
        upserts.upsertDailyPrices(
                List.of(new InstrumentPriceDaily(world, JAN, new BigDecimal("1"), "EUR")), KeyColumn.ISIN, worldIsin);
        InstrumentPriceDaily manual = new InstrumentPriceDaily(gold, FEB, new BigDecimal("54"), "EUR");
        manual.setSource(PriceSource.MANUAL);
        upserts.upsertImportedCloses(List.of(manual), Set.of(PriceSource.PROVIDER));

        String csv = sheet("€ 1.050,00");
        user.postCsv("/api/import/sheet/net-worth", csv)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.months").value(4))
                .andExpect(jsonPath("$.references").value(3))
                .andExpect(jsonPath("$.firstMonth").value("2024-01"))
                .andExpect(jsonPath("$.lastMonth").value("2024-03"))
                // World Jan/Feb/Mar, Gold Mar (Feb has a manual close, Jan holds no gold).
                .andExpect(jsonPath("$.pricesStored").value(4))
                .andExpect(jsonPath("$.errors", hasSize(0)))
                .andExpect(jsonPath("$.instruments", hasSize(2)))
                // Matched case-insensitively.
                .andExpect(jsonPath("$.instruments[0].instrumentId").value(world))
                .andExpect(jsonPath("$.instruments[0].name").value(worldName))
                .andExpect(jsonPath("$.instruments[1].column").value(goldName))
                .andExpect(jsonPath("$.comparison", hasSize(3)))
                .andExpect(jsonPath("$.comparison[0].month").value("2024-01"))
                .andExpect(jsonPath("$.comparison[0].sheetLiquidity").value(3000.0))
                .andExpect(jsonPath("$.comparison[0].maneyLiquidity").value(3000.0))
                .andExpect(jsonPath("$.comparison[0].difference").value(0.0))
                .andExpect(jsonPath("$.comparison[1].maneyLiquidity").value(1800.0))
                .andExpect(jsonPath("$.comparison[2].maneyLiquidity").value(2400.0))
                .andExpect(jsonPath("$.comparison[2].difference").value(100.0))
                // Unused all-zero column, gold worth 5 while none is held, the kept manual close, the current month.
                .andExpect(jsonPath("$.warnings", hasSize(4)))
                .andExpect(jsonPath("$.warnings[?(@.message =~ /.*Unused Fund.*/)]", hasSize(1)))
                .andExpect(jsonPath("$.warnings[?(@.row == 2)].message", hasSize(1)))
                .andExpect(jsonPath("$.warnings[?(@.row == 5)].message", hasSize(1)));

        assertThat(references.findByUserIdAndMonthBetweenOrderByMonth(
                        userId, LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 1)))
                .isEmpty();
        assertThat(prices(world).get(JAN).getSource()).isEqualTo(PriceSource.PROVIDER);

        user.postCsv("/api/import/sheet/net-worth?dryRun=false", csv)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.pricesStored").value(4));

        Map<LocalDate, InstrumentPriceDaily> worldPrices = prices(world);
        assertThat(worldPrices).containsOnlyKeys(JAN, FEB, MAR);
        assertClose(worldPrices.get(JAN), "105", PriceSource.SHEET); // 1050 / 10
        assertClose(worldPrices.get(FEB), "110", PriceSource.SHEET); // 2200 / 20
        assertClose(worldPrices.get(MAR), "115", PriceSource.SHEET); // 1725 / 15
        Map<LocalDate, InstrumentPriceDaily> goldPrices = prices(gold);
        assertThat(goldPrices).containsOnlyKeys(FEB, MAR);
        assertClose(goldPrices.get(FEB), "54", PriceSource.MANUAL);
        assertClose(goldPrices.get(MAR), "60", PriceSource.SHEET); // 120 / 2

        List<NetWorthReference> stored = references.findByUserIdAndMonthBetweenOrderByMonth(
                userId, LocalDate.of(2024, 1, 1), LocalDate.of(2099, 12, 1));
        assertThat(stored)
                .extracting(NetWorthReference::getMonth)
                .containsExactly(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1), LocalDate.of(2024, 3, 1));
        NetWorthReference january = stored.getFirst();
        assertThat(january.getLiquidity()).isEqualByComparingTo("3000");
        assertThat(january.getInvestments()).isEqualByComparingTo("1055");
        assertThat(january.getInvested()).isEqualByComparingTo("1000");
        assertThat(january.getTotal()).isEqualByComparingTo("4055");

        // Re-importing replaces the references and the sheet's closes.
        user.postCsv(
                        "/api/import/sheet/net-worth?dryRun=false",
                        sheet("€ 1.100,00").replace("\"€ 3.000,00\"", "\"€ 2.900,00\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.comparison[0].difference").value(100.0));
        assertClose(prices(world).get(JAN), "110", PriceSource.SHEET);
        stored = references.findByUserIdAndMonthBetweenOrderByMonth(
                userId, LocalDate.of(2024, 1, 1), LocalDate.of(2099, 12, 1));
        assertThat(stored).hasSize(3);
        assertThat(stored.getFirst().getLiquidity()).isEqualByComparingTo("2900");
    }

    @Test
    void anUnmatchedColumnWithValuesIsAnErrorAndBlocksTheImport() throws Exception {
        String csv = sheet("€ 1.050,00")
                .replace("Unused Fund", "Sold Long Ago")
                .replace(
                        "\"€ 1.800,00\",\"€ 2.200,00\",\"€ 110,00\",\"€ 0,00\"",
                        "\"€ 1.800,00\",\"€ 2.200,00\",\"€ 110,00\",\"€ 7,00\"");

        user.postCsv("/api/import/sheet/net-worth", csv)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].row").value(0))
                .andExpect(jsonPath("$.errors[0].message", containsString("Sold Long Ago")));

        user.postCsv("/api/import/sheet/net-worth?dryRun=false", csv).andExpect(status().isBadRequest());
        assertThat(prices(world)).isEmpty();
        assertThat(references.findByUserIdAndMonthBetweenOrderByMonth(
                        userId, LocalDate.of(2024, 1, 1), LocalDate.of(2099, 12, 1)))
                .isEmpty();
    }

    @Test
    void columnsOnlyMatchTheUsersOwnInstruments() throws Exception {
        // Another user has no trades of these instruments, so their columns (with values) match nothing.
        Api.User other = new Api(mvc).newUser();
        other.postCsv("/api/import/sheet/net-worth", sheet("€ 1.050,00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instruments", hasSize(0)))
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.pricesStored").value(0));
        other.postCsv("/api/import/sheet/net-worth?dryRun=false", sheet("€ 1.050,00"))
                .andExpect(status().isBadRequest());
        assertThat(prices(world)).isEmpty();
    }

    @Test
    void deletingAllDataRemovesTheReferencesAndKeepsTheSharedCloses() throws Exception {
        user.postCsv("/api/import/sheet/net-worth?dryRun=false", sheet("€ 1.050,00"))
                .andExpect(status().isOk());

        user.post("/api/user/me/delete-data", """
                        {"confirm":"DELETE"}""").andExpect(status().isNoContent());

        assertThat(references.findByUserIdAndMonthBetweenOrderByMonth(
                        userId, LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 1)))
                .isEmpty();
        assertThat(prices(world).get(JAN).getSource()).isEqualTo(PriceSource.SHEET);
    }

    @Test
    void anotherTabIsRejected() throws Exception {
        user.postCsv("/api/import/sheet/net-worth", "Data,Importo,Da,A\n01/01/2025,1,X,\n")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("Storico Patrimonio")));
    }

    private static void assertClose(InstrumentPriceDaily price, String close, PriceSource source) {
        assertThat(price.getClose()).isEqualByComparingTo(close);
        assertThat(price.getSource()).isEqualTo(source);
        assertThat(price.getCurrency()).isEqualTo("EUR");
    }

    private Map<LocalDate, InstrumentPriceDaily> prices(long instrumentId) {
        return dailyPrices.findByInstrumentIdOrderByPriceDateAsc(instrumentId).stream()
                .collect(Collectors.toMap(InstrumentPriceDaily::getPriceDate, p -> p));
    }

    private long instrument(String isin, String name) throws Exception {
        return id(user.post("/api/instruments", """
                        {"isin":"%s","name":"%s","symbol":null,"currency":"EUR","assetClass":"EQUITY"}""".formatted(isin, name)).andExpect(status().isCreated()));
    }

    private long account(String name, String type) throws Exception {
        return id(user.post("/api/accounts", """
                        {"name":"%s","type":"%s","currency":"EUR"}""".formatted(name, type)).andExpect(status().isCreated()));
    }

    private void balance(long account, String amount) throws Exception {
        user.post("/api/accounts/" + account + "/balance", """
                        {"balance":%s,"date":"2024-01-01"}""".formatted(amount))
                .andExpect(status().isOk());
    }

    private void trade(long instrument, long account, String date, String side, String quantity, String amount)
            throws Exception {
        user.post("/api/trades", """
                        {"date":"%s","side":"%s","instrumentId":%d,"accountId":%d,"quantity":%s,"amount":%s}""".formatted(date, side, instrument, account, quantity, amount))
                .andExpect(status().isCreated());
    }
}
