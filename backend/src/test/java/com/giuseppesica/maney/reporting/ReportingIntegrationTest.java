package com.giuseppesica.maney.reporting;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.giuseppesica.maney.reporting.model.NetWorthReference;
import com.giuseppesica.maney.reporting.model.NetWorthReferenceRepository;
import com.giuseppesica.maney.reporting.service.NetWorthService;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;

/**
 * The reports through the API against a real Postgres, with the clock fixed at Friday 2026-12-11 12:00 in Rome, so
 * every period start and month end below is known and the expected figures are computed by hand. Market data is off:
 * quotes, closes and FX rates are seeded with the repositories (in this context's own database).
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, ReportingIntegrationTest.FixedClock.class})
class ReportingIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-11T11:00:00Z");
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
    private FxRateRepository fxRates;

    @Autowired
    private NetWorthReferenceRepository references;

    @Autowired
    private NetWorthService netWorthService;

    private Api.User user;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        // USD per EUR. The same rows in every test (the table is global).
        usd("2026-05-29", "1.25");
        usd("2026-09-30", "1.1");
        usd("2026-10-30", "1.0");
        usd("2026-11-02", "1.1");
        usd("2026-12-10", "1.1");
    }

    private void usd(String date, String rate) {
        fxRates.save(new FxRate(LocalDate.parse(date), "USD", new BigDecimal(rate)));
    }

    private long account(Api.User owner, String name, String type, String currency) throws Exception {
        return id(
                owner.post("/api/accounts", """
                        {"name":"%s","type":"%s","currency":"%s"}""".formatted(name, type, currency)).andExpect(status().isCreated()));
    }

    private void balance(Api.User owner, long accountId, String balance, String date) throws Exception {
        owner.post("/api/accounts/" + accountId + "/balance", """
                        {"balance":%s,"date":"%s"}""".formatted(balance, date))
                .andExpect(status().isOk());
    }

    private void transaction(Api.User owner, String json) throws Exception {
        owner.post("/api/transactions", json).andExpect(status().isCreated());
    }

    private void expense(long accountId, String amount, String date, Long categoryId) throws Exception {
        transaction(user, """
                {"date":"%s","kind":"EXPENSE","amount":%s,"fromAccountId":%d,"categoryId":%s}""".formatted(date, amount, accountId, categoryId));
    }

    private void income(long accountId, String amount, String date, Long categoryId) throws Exception {
        transaction(user, """
                {"date":"%s","kind":"INCOME","amount":%s,"toAccountId":%d,"categoryId":%s}""".formatted(date, amount, accountId, categoryId));
    }

    private Instrument instrument(String name, AssetClass assetClass) {
        return instruments.save(new Instrument(TestIsins.next(), name, "EUR", assetClass));
    }

    private void quote(Instrument instrument, String price, String previousClose) {
        InstrumentQuote quote = new InstrumentQuote(instrument.getId());
        quote.setPrice(new BigDecimal(price));
        quote.setCurrency(instrument.getCurrency());
        quote.setPreviousClose(previousClose == null ? null : new BigDecimal(previousClose));
        quote.setQuotedAt(Instant.parse(QUOTED_AT));
        quote.setFetchedAt(Instant.parse(QUOTED_AT).plusSeconds(30));
        quote.setSource("test");
        quotes.save(quote);
    }

    private void close(Instrument instrument, String date, String close) {
        dailyPrices.save(new InstrumentPriceDaily(
                instrument.getId(), LocalDate.parse(date), new BigDecimal(close), instrument.getCurrency()));
    }

    private void trade(
            Api.User owner, String side, Instrument instrument, Long accountId, String date, String qty, String amount)
            throws Exception {
        trade(owner, side, instrument, accountId, date, qty, amount, "0");
    }

    private void trade(
            Api.User owner,
            String side,
            Instrument instrument,
            Long accountId,
            String date,
            String qty,
            String amount,
            String taxes)
            throws Exception {
        owner.linkInstrument(instrument.getIsin());
        owner.post("/api/trades", """
                        {"date":"%s","side":"%s","instrumentId":%d,"accountId":%d,"quantity":%s,"amount":%s,"taxes":%s}""".formatted(date, side, instrument.getId(), accountId, qty, amount, taxes))
                .andExpect(status().isCreated());
    }

    private long categoryId(String name) throws Exception {
        List<Number> ids = read(user.get("/api/categories"), "$[?(@.name == '" + name + "')].id");
        return ids.getFirst().longValue();
    }

    private long subcategory(long parentId, String name) throws Exception {
        return id(user.post("/api/categories", """
                        {"name":"%s","parentId":%d}""".formatted(name, parentId)).andExpect(status().isCreated()));
    }

    private long userId(Api.User owner) throws Exception {
        return ((Number) read(owner.get("/api/user/me"), "$.id")).longValue();
    }

    @Test
    void netWorthAddsLiquidityInvestmentsAndOtherAssets() throws Exception {
        long conto = account(user, "Conto", "CHECKING", "EUR");
        balance(user, conto, "10000", "2025-12-31");
        expense(conto, "100", "2026-12-20", null); // dated after today: not in today's balance
        long dollari = account(user, "Dollari", "CHECKING", "USD");
        balance(user, dollari, "1100", "2026-06-01");
        long vecchio = account(user, "Vecchio", "SAVINGS", "EUR");
        balance(user, vecchio, "500", "2026-01-01");
        user.put("/api/accounts/" + vecchio, """
                        {"name":"Vecchio","type":"SAVINGS","currency":"EUR","archived":true}""").andExpect(status().isOk());
        long chiuso = account(user, "Chiuso", "SAVINGS", "EUR");
        user.put("/api/accounts/" + chiuso, """
                        {"name":"Chiuso","type":"SAVINGS","currency":"EUR","archived":true}""").andExpect(status().isOk());
        long broker = account(user, "Broker", "BROKER", "EUR");
        balance(user, broker, "5000", "2026-01-01");
        Instrument equity = instrument("Mondo", AssetClass.EQUITY);
        Instrument bond = instrument("Bond", AssetClass.BOND);
        Instrument unquoted = instrument("Senza prezzo", AssetClass.EQUITY);
        trade(user, "BUY", equity, broker, "2026-03-02", "10", "1000");
        trade(user, "BUY", bond, broker, "2026-04-01", "20", "2000");
        trade(user, "BUY", unquoted, broker, "2026-05-04", "1", "50");
        quote(equity, "120", "118");
        quote(bond, "99", null);
        user.post("/api/user/portfolio/illiquid-assets", """
                        {"name":"Auto","estimatedValue":8000}""").andExpect(status().isCreated());

        user.get("/api/reports/net-worth")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-12-11"))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.lastQuoteAt").value(QUOTED_AT))
                .andExpect(jsonPath("$.refreshing").value(false))
                // 13450 liquidity + 3180 investments + 8000 other assets; tax 26% of the equity's 200 gain.
                .andExpect(jsonPath("$.total").value(24630.00))
                .andExpect(jsonPath("$.totalNetOfTax").value(24578.00))
                .andExpect(jsonPath("$.liquidity.total").value(13450.00))
                .andExpect(jsonPath("$.liquidity.accounts[*].name", contains("Broker", "Conto", "Dollari", "Vecchio")))
                .andExpect(jsonPath("$.liquidity.accounts[0].type").value("BROKER"))
                .andExpect(jsonPath("$.liquidity.accounts[0].balance").value(1950.00))
                .andExpect(jsonPath("$.liquidity.accounts[1].balance").value(10000.00))
                .andExpect(jsonPath("$.liquidity.accounts[2].currency").value("USD"))
                .andExpect(jsonPath("$.liquidity.accounts[2].balance").value(1100.00))
                .andExpect(jsonPath("$.liquidity.accounts[2].balanceEur").value(1000.00))
                .andExpect(jsonPath("$.liquidity.accounts[3].balanceEur").value(500.00))
                .andExpect(jsonPath("$.investments.marketValue").value(3180.00))
                .andExpect(jsonPath("$.investments.costBasis").value(3000.00))
                .andExpect(jsonPath("$.investments.unrealizedGain").value(180.00))
                .andExpect(jsonPath("$.investments.estimatedTax").value(52.00))
                .andExpect(jsonPath("$.investments.missingPrices").value(1))
                .andExpect(jsonPath("$.otherAssets.total").value(8000.00))
                .andExpect(jsonPath("$.otherAssets.items[0].name").value("Auto"))
                .andExpect(jsonPath("$.otherAssets.items[0].value").value(8000.00))
                .andExpect(jsonPath("$.allocation[*].key", contains("LIQUIDITY", "OTHER_ASSETS", "BOND", "EQUITY")))
                .andExpect(jsonPath("$.allocation[0].value").value(13450.00))
                .andExpect(jsonPath("$.allocation[0].pct").value(0.5461))
                .andExpect(jsonPath("$.allocation[1].pct").value(0.3248))
                .andExpect(jsonPath("$.allocation[2].value").value(1980.00))
                .andExpect(jsonPath("$.allocation[2].pct").value(0.0804))
                .andExpect(jsonPath("$.allocation[3].pct").value(0.0487));

        // The importer's comparison figure: archived accounts count, a past date sees only the postings up to it.
        long me = userId(user);
        Assertions.assertThat(netWorthService.liquidityAt(me, LocalDate.of(2026, 12, 11)))
                .hasValueSatisfying(v -> Assertions.assertThat(v).isEqualByComparingTo("13450.00"));
        Assertions.assertThat(netWorthService.liquidityAt(me, LocalDate.of(2026, 1, 1)))
                .hasValueSatisfying(v -> Assertions.assertThat(v).isEqualByComparingTo("15500.00"));
        // Before the first USD rate the USD account is still empty, so the total is known.
        Assertions.assertThat(netWorthService.liquidityAt(me, LocalDate.of(2026, 5, 28)))
                .hasValueSatisfying(v -> Assertions.assertThat(v).isEqualByComparingTo("12450.00"));
    }

    @Test
    void historyValuesEveryMonthEnd() throws Exception {
        long conto = account(user, "Conto", "CHECKING", "EUR");
        balance(user, conto, "1000", "2026-08-31");
        income(conto, "500", "2026-09-15", null);
        expense(conto, "200", "2026-10-05", null);
        long dollari = account(user, "Dollari", "CHECKING", "USD");
        balance(user, dollari, "220", "2026-09-30");
        long broker = account(user, "Broker", "BROKER", "EUR");
        balance(user, broker, "3000", "2026-08-31");
        Instrument etf = instrument("Mondo", AssetClass.EQUITY);
        trade(user, "BUY", etf, broker, "2026-09-10", "10", "1000");
        trade(user, "SELL", etf, broker, "2026-11-20", "4", "480");
        close(etf, "2026-09-29", "105");
        close(etf, "2026-11-27", "110");
        quote(etf, "115", "114");
        NetWorthReference reference = new NetWorthReference(userId(user), LocalDate.of(2026, 9, 1));
        reference.set(
                new BigDecimal("3690.5"), new BigDecimal("1050"), new BigDecimal("1000"), new BigDecimal("4740.5"));
        references.save(reference);

        user.get("/api/reports/net-worth/history")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(
                        jsonPath("$.months[*].month", contains("2026-08", "2026-09", "2026-10", "2026-11", "2026-12")))
                .andExpect(jsonPath("$.months[*].partial", contains(false, false, false, false, true)))
                // August: opening balances only.
                .andExpect(jsonPath("$.months[0].date").value("2026-08-31"))
                .andExpect(jsonPath("$.months[0].liquidity").value(4000.00))
                .andExpect(jsonPath("$.months[0].investments").value(0.00))
                .andExpect(jsonPath("$.months[0].total").value(4000.00))
                .andExpect(jsonPath("$.months[0].instruments", empty()))
                .andExpect(jsonPath("$.months[0].reference").value(nullValue()))
                // September: 1500 + 220 USD at 1.1 + 2000; 10 units at the 09-29 close of 105.
                .andExpect(jsonPath("$.months[1].liquidity").value(3700.00))
                .andExpect(jsonPath("$.months[1].investments").value(1050.00))
                .andExpect(jsonPath("$.months[1].invested").value(1000.00))
                .andExpect(jsonPath("$.months[1].gains").value(50.00))
                .andExpect(jsonPath("$.months[1].total").value(4750.00))
                .andExpect(jsonPath("$.months[1].instruments[0].instrumentId").value(etf.getId()))
                .andExpect(jsonPath("$.months[1].instruments[0].name").value("Mondo"))
                .andExpect(jsonPath("$.months[1].instruments[0].quantity").value(10))
                .andExpect(jsonPath("$.months[1].instruments[0].value").value(1050.00))
                .andExpect(jsonPath("$.months[1].instruments[0].estimated").value(false))
                .andExpect(jsonPath("$.months[1].reference.liquidity").value(3690.50))
                .andExpect(jsonPath("$.months[1].reference.investments").value(1050.00))
                .andExpect(jsonPath("$.months[1].reference.invested").value(1000.00))
                .andExpect(jsonPath("$.months[1].reference.total").value(4740.50))
                // October ends on a Saturday; the last close is 32 days old, so the buy's unit price (100) is used.
                .andExpect(jsonPath("$.months[2].date").value("2026-10-31"))
                .andExpect(jsonPath("$.months[2].liquidity").value(3520.00))
                .andExpect(jsonPath("$.months[2].investments").value(1000.00))
                .andExpect(jsonPath("$.months[2].instruments[0].estimated").value(true))
                .andExpect(jsonPath("$.months[2].gains").value(0.00))
                .andExpect(jsonPath("$.months[2].total").value(4520.00))
                .andExpect(jsonPath("$.months[2].reference").value(nullValue()))
                // November: 6 units left at the 11-27 close, cost 600 after selling 4 of 10.
                .andExpect(jsonPath("$.months[3].liquidity").value(3980.00))
                .andExpect(jsonPath("$.months[3].instruments[0].quantity").value(6))
                .andExpect(jsonPath("$.months[3].investments").value(660.00))
                .andExpect(jsonPath("$.months[3].invested").value(600.00))
                .andExpect(jsonPath("$.months[3].gains").value(60.00))
                .andExpect(jsonPath("$.months[3].total").value(4640.00))
                // December so far: valued today, at the latest quote.
                .andExpect(jsonPath("$.months[4].date").value("2026-12-11"))
                .andExpect(jsonPath("$.months[4].liquidity").value(3980.00))
                .andExpect(jsonPath("$.months[4].investments").value(690.00))
                .andExpect(jsonPath("$.months[4].instruments[0].estimated").value(false))
                .andExpect(jsonPath("$.months[4].gains").value(90.00))
                .andExpect(jsonPath("$.months[4].total").value(4670.00));

        user.get("/api/reports/net-worth/history?from=2026-10&to=2026-11")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.months[*].month", contains("2026-10", "2026-11")))
                .andExpect(jsonPath("$.months[*].total", contains(4520.00, 4640.00)));
        // The importer's comparison: the same month-end liquidity in one pass, equal to liquidityAt month by month.
        long me = userId(user);
        List<YearMonth> months =
                List.of(YearMonth.of(2026, 11), YearMonth.of(2026, 8), YearMonth.of(2026, 9), YearMonth.of(2026, 10));
        Map<YearMonth, Optional<BigDecimal>> liquidity = netWorthService.liquidityAtMonthEnds(me, months);
        Assertions.assertThat(liquidity.keySet())
                .containsExactly(
                        YearMonth.of(2026, 8), YearMonth.of(2026, 9), YearMonth.of(2026, 10), YearMonth.of(2026, 11));
        Assertions.assertThat(
                        liquidity.values().stream().map(Optional::orElseThrow).toList())
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(
                        new BigDecimal("4000"), new BigDecimal("3700"), new BigDecimal("3520"), new BigDecimal("3980"));
        for (YearMonth month : months) {
            Assertions.assertThat(netWorthService.liquidityAt(me, month.atEndOfMonth()))
                    .isEqualTo(liquidity.get(month));
        }

        // Months before the first posting are valued too (at zero) when asked for.
        user.get("/api/reports/net-worth/history?from=2026-07&to=2026-08")
                .andExpect(jsonPath("$.months[*].total", contains(0.00, 4000.00)));
    }

    @Test
    void monthsBeforeTheFirstDataComeFromTheSheet() throws Exception {
        Long me = userId(user);
        sheetMonth(me, 2026, 7, "700", "50");
        sheetMonth(me, 2026, 8, "800", "60");
        sheetMonth(me, 2026, 9, "900", "70");

        // Nothing in Maney yet: the sheet is all there is.
        user.get("/api/reports/net-worth/history")
                .andExpect(jsonPath("$.months", empty()))
                .andExpect(jsonPath("$.earlier[*].month", contains("2026-07", "2026-08", "2026-09")));

        balance(user, account(user, "Conto", "CHECKING", "EUR"), "1000", "2026-09-30");
        user.get("/api/reports/net-worth/history")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.earlier[*].month", contains("2026-07", "2026-08")))
                .andExpect(jsonPath("$.earlier[0].liquidity").value(700.00))
                .andExpect(jsonPath("$.earlier[0].investments").value(50.00))
                .andExpect(jsonPath("$.earlier[0].total").value(750.00))
                // From the first data on, Maney's figures come first and the sheet's are next to them.
                .andExpect(jsonPath("$.months[0].month").value("2026-09"))
                .andExpect(jsonPath("$.months[0].total").value(1000.00))
                .andExpect(jsonPath("$.months[0].reference.total").value(970.00));
        user.get("/api/reports/net-worth/history?to=2026-07")
                .andExpect(jsonPath("$.months", empty()))
                .andExpect(jsonPath("$.earlier[*].month", contains("2026-07")));
        // An explicit start lists Maney's own months only.
        user.get("/api/reports/net-worth/history?from=2026-08")
                .andExpect(jsonPath("$.earlier", empty()))
                .andExpect(jsonPath("$.months[0].total").value(0.00));

        new Api(mvc).newUser().get("/api/reports/net-worth/history").andExpect(jsonPath("$.earlier", empty()));
    }

    @Test
    void theSheetIsUsedUntilTheAccountsBeginEvenAfterTheFirstInvestment() throws Exception {
        Long me = userId(user);
        for (int month = 7; month <= 11; month++) {
            sheetMonth(me, 2026, month, "500", "100");
        }
        // Bought without an account, as the trades imported from the sheet are; the accounts come two months later.
        Instrument etf = instrument("Mondo", AssetClass.EQUITY);
        trade(user, "BUY", etf, null, "2026-08-10", "1", "100");
        user.get("/api/reports/net-worth/history")
                .andExpect(jsonPath("$.accountsFrom").value(nullValue()))
                .andExpect(jsonPath(
                        "$.earlier[*].month", contains("2026-07", "2026-08", "2026-09", "2026-10", "2026-11")));

        long conto = account(user, "Conto", "CHECKING", "EUR");
        income(conto, "20", "2026-09-01", null);
        expense(conto, "20", "2026-09-20", null);
        balance(user, conto, "1000", "2026-10-31");
        user.get("/api/reports/net-worth/history")
                .andExpect(status().isOk())
                // September's movements leave nothing in the account.
                .andExpect(jsonPath("$.accountsFrom").value("2026-10"))
                .andExpect(jsonPath("$.earlier[*].month", contains("2026-07", "2026-08", "2026-09")))
                .andExpect(jsonPath("$.months[0].month").value("2026-08"))
                .andExpect(jsonPath("$.months[2].liquidity").value(1000.00));
        user.get("/api/reports/net-worth/history?to=2026-08")
                .andExpect(jsonPath("$.accountsFrom").value(nullValue()))
                .andExpect(jsonPath("$.earlier[*].month", contains("2026-07", "2026-08")));
    }

    private void sheetMonth(Long userId, int year, int month, String liquidity, String investments) {
        NetWorthReference reference = new NetWorthReference(userId, LocalDate.of(year, month, 1));
        BigDecimal cash = new BigDecimal(liquidity);
        BigDecimal value = new BigDecimal(investments);
        reference.set(cash, value, value, cash.add(value));
        references.save(reference);
    }

    @Test
    void historyWithoutAPriceForTodayLeavesThePositionUnvalued() throws Exception {
        long broker = account(user, "Broker", "BROKER", "EUR");
        balance(user, broker, "1000", "2026-11-01");
        Instrument unquoted = instrument("Senza quotazione", AssetClass.EQUITY);
        trade(user, "BUY", unquoted, broker, "2026-11-10", "2", "200");

        user.get("/api/reports/net-worth/history")
                .andExpect(jsonPath("$.months[*].month", contains("2026-11", "2026-12")))
                .andExpect(jsonPath("$.months[0].instruments[0].value").value(200.00))
                .andExpect(jsonPath("$.months[0].instruments[0].estimated").value(true))
                .andExpect(jsonPath("$.months[0].total").value(1000.00))
                .andExpect(jsonPath("$.months[1].instruments[0].value").value(nullValue()))
                .andExpect(jsonPath("$.months[1].investments").value(0.00))
                .andExpect(jsonPath("$.months[1].invested").value(0.00))
                .andExpect(jsonPath("$.months[1].total").value(800.00));
    }

    @Test
    void cashFlowPivotsCountedTransactionsByMonthAndCategory() throws Exception {
        long spesa = categoryId("Spesa");
        long stipendio = categoryId("Stipendio");
        long auto = categoryId("Auto");
        long supermercato = subcategory(spesa, "Supermercato");
        long mercato = subcategory(spesa, "Mercato");
        long conto = account(user, "Conto", "CHECKING", "EUR");
        long risparmi = account(user, "Risparmi", "SAVINGS", "EUR");
        long dollari = account(user, "Dollari", "CHECKING", "USD");
        long broker = account(user, "Broker", "BROKER", "EUR");

        balance(user, conto, "5000", "2026-10-01");
        income(conto, "2000", "2026-10-27", stipendio);
        expense(conto, "300", "2026-10-05", supermercato);
        expense(conto, "50", "2026-10-06", spesa);
        expense(conto, "100", "2026-10-07", auto);
        expense(conto, "20", "2026-10-08", null);
        transaction(user, """
                {"date":"2026-10-09","kind":"TRANSFER","amount":500,"fromAccountId":%d,"toAccountId":%d}""".formatted(conto, risparmi));
        transaction(user, """
                {"date":"2026-10-10","kind":"EXPENSE","amount":999,"fromAccountId":%d,"categoryId":%d,"counted":false}""".formatted(conto, spesa));
        trade(user, "BUY", instrument("Comprato", AssetClass.EQUITY), broker, "2026-10-12", "1", "100");
        expense(conto, "77", "2026-09-30", auto); // outside the range
        income(conto, "2000", "2026-11-27", stipendio);
        expense(conto, "200", "2026-11-05", supermercato);
        expense(dollari, "22", "2026-11-02", mercato); // 22 USD at 1.1 = 20 EUR

        user.get("/api/reports/cash-flow?from=2026-10&to=2026-11")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.months", contains("2026-10", "2026-11")))
                .andExpect(jsonPath("$.categories[*].name", contains("Spesa", "Auto", null, "Stipendio")))
                .andExpect(jsonPath("$.categories[0].categoryId").value(spesa))
                .andExpect(jsonPath("$.categories[0].emoji").value("🛒"))
                .andExpect(jsonPath("$.categories[0].amounts", contains(-350.00, -220.00)))
                .andExpect(jsonPath("$.categories[0].total").value(-570.00))
                // Subcategories, biggest expense first; "other" holds what was put on Spesa itself.
                .andExpect(
                        jsonPath("$.categories[0].subcategories[*].categoryId", contains((int) supermercato, null, (int)
                                mercato)))
                .andExpect(jsonPath("$.categories[0].subcategories[*].name", contains("Supermercato", null, "Mercato")))
                .andExpect(jsonPath("$.categories[0].subcategories[0].amounts", contains(-300.00, -200.00)))
                .andExpect(jsonPath("$.categories[0].subcategories[0].total").value(-500.00))
                .andExpect(jsonPath("$.categories[0].subcategories[1].amounts", contains(-50.00, 0.00)))
                .andExpect(jsonPath("$.categories[0].subcategories[2].amounts", contains(0.00, -20.00)))
                // A category used only directly has no subcategory rows.
                .andExpect(jsonPath("$.categories[1].amounts", contains(-100.00, 0.00)))
                .andExpect(jsonPath("$.categories[1].subcategories", empty()))
                .andExpect(jsonPath("$.categories[2].categoryId").value(nullValue()))
                .andExpect(jsonPath("$.categories[2].amounts", contains(-20.00, 0.00)))
                .andExpect(jsonPath("$.categories[2].subcategories", empty()))
                .andExpect(jsonPath("$.categories[3].amounts", contains(2000.00, 2000.00)))
                .andExpect(jsonPath("$.categories[3].total").value(4000.00))
                .andExpect(jsonPath("$.totals.income", contains(2000.00, 2000.00)))
                .andExpect(jsonPath("$.totals.expense", contains(-470.00, -220.00)))
                .andExpect(jsonPath("$.totals.net", contains(1530.00, 1780.00)))
                .andExpect(jsonPath("$.totals.savingsRate", contains(0.765, 0.89)))
                .andExpect(jsonPath("$.totals.incomeTotal").value(4000.00))
                .andExpect(jsonPath("$.totals.expenseTotal").value(-690.00))
                .andExpect(jsonPath("$.totals.netTotal").value(3310.00))
                .andExpect(jsonPath("$.totals.savingsRateTotal").value(0.8275));

        // Default: January of this year to this month. A month without income has no savings rate.
        user.get("/api/reports/cash-flow")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.months", hasSize(12)))
                .andExpect(jsonPath("$.months[0]").value("2026-01"))
                .andExpect(jsonPath("$.months[11]").value("2026-12"))
                .andExpect(jsonPath("$.totals.savingsRate[0]").value(nullValue()))
                .andExpect(jsonPath("$.totals.expense[8]").value(-77.00));
    }

    @Test
    void cashFlowKeepsIncomeAndExpensesOfACategoryApart() throws Exception {
        long casa = categoryId("Casa");
        long bollette = subcategory(casa, "Bollette");
        long conto = account(user, "Conto", "CHECKING", "EUR");
        expense(conto, "100", "2026-11-05", casa);
        expense(conto, "30", "2026-11-05", bollette);
        income(conto, "50", "2026-11-05", casa);
        income(conto, "500", "2026-10-05", casa);

        user.get("/api/reports/cash-flow?from=2026-10&to=2026-11")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories[*].kind", contains("EXPENSE", "INCOME")))
                .andExpect(jsonPath("$.categories[*].categoryId", contains((int) casa, (int) casa)))
                .andExpect(jsonPath("$.categories[0].amounts", contains(0.00, -130.00)))
                .andExpect(jsonPath("$.categories[0].subcategories[*].amounts[1]", contains(-100.00, -30.00)))
                .andExpect(jsonPath("$.categories[1].amounts", contains(500.00, 50.00)))
                .andExpect(jsonPath("$.categories[1].subcategories", empty()))
                .andExpect(jsonPath("$.totals.income", contains(500.00, 50.00)))
                .andExpect(jsonPath("$.totals.expense", contains(0.00, -130.00)))
                .andExpect(jsonPath("$.totals.net", contains(500.00, -80.00)));
    }

    @Test
    void performanceMeasuresEveryPeriod() throws Exception {
        long broker = account(user, "Broker", "BROKER", "EUR");
        balance(user, broker, "10000", "2025-11-01");
        Instrument held = instrument("Mondo", AssetClass.EQUITY);
        Instrument closed = instrument("Venduto", AssetClass.EQUITY);
        trade(user, "BUY", held, broker, "2025-12-01", "10", "1000");
        trade(user, "BUY", closed, broker, "2026-02-02", "5", "500");
        trade(user, "SELL", closed, broker, "2026-03-02", "5", "600", "26");
        trade(user, "BUY", held, broker, "2026-06-01", "10", "1200");
        trade(user, "SELL", held, broker, "2026-12-02", "5", "650", "26");
        close(held, "2025-12-10", "102");
        close(held, "2025-12-31", "105");
        close(held, "2026-11-11", "125");
        close(held, "2026-12-04", "128");
        quote(held, "140", "138");

        ResultActions result = user.get("/api/reports/performance")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asOf").value("2026-12-11"))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.refreshing").value(false))
                .andExpect(jsonPath("$.instruments[*].name", contains("Mondo", "Venduto")))
                .andExpect(jsonPath("$.instruments[0].isin").value(held.getIsin()))
                .andExpect(jsonPath("$.instruments[0].open").value(true))
                // 15 units at 140 = 2100, cost 1650; sold 5 of 20 (cost 550) for 650, 26 withheld.
                .andExpect(jsonPath("$.instruments[0].grossGain").value(550.00))
                .andExpect(jsonPath("$.instruments[0].estimatedTax").value(117.00))
                .andExpect(jsonPath("$.instruments[0].realizedGain").value(100.00))
                .andExpect(jsonPath("$.instruments[0].realizedTaxes").value(26.00))
                .andExpect(jsonPath("$.instruments[0].netGain").value(407.00))
                .andExpect(jsonPath("$.instruments[1].open").value(false))
                .andExpect(jsonPath("$.instruments[1].grossGain").value(100.00))
                .andExpect(jsonPath("$.instruments[1].netGain").value(74.00))
                .andExpect(jsonPath("$.instruments[1].estimatedTax").value(0.00))
                .andExpect(jsonPath("$.total.grossGain").value(650.00))
                .andExpect(jsonPath("$.total.realizedGain").value(200.00))
                .andExpect(jsonPath("$.total.realizedTaxes").value(52.00))
                .andExpect(jsonPath("$.total.estimatedTax").value(117.00))
                .andExpect(jsonPath("$.total.netGain").value(481.00));

        String held1 = "$.instruments[0].periods";
        // 1D: from the previous close (138); the gain is the day change.
        expectPeriod(result, held1 + "['1D']", "2026-12-10", 2070, 2100, 0, 30, 0.0145, 0.0145, 0.0145, null);
        expectPeriod(result, held1 + "['1W']", "2026-12-04", 1920, 2100, 0, 180, 0.0938, 0.0938, 0.0938, null);
        // 1M: 20 units at the 11-11 close; the 12-02 sell brings 624 out (weight 9/30).
        expectPeriod(result, held1 + "['1M']", "2026-11-11", 2500, 2100, -624, 224, 0.0896, 0.0969, 0.1088, 2.0709);
        expectPeriod(result, held1 + "['YTD']", "2025-12-31", 1050, 2100, 576, 474, 0.2107, 0.2780, 0.3200, 0.3026);
        expectPeriod(result, held1 + "['1Y']", "2025-12-11", 1020, 2100, 576, 504, 0.2270, 0.3075, 0.3588, 0.3150);
        // The price went from 100 to 140; the sell's 26 of tax cost 1% of the 2600 held that day.
        expectPeriod(result, held1 + "['ALL']", "2025-11-30", 0, 2100, 1576, 524, 0.2382, 0.3278, 0.3860, 0.3254);
        // The closed position: nothing at either end of the year, a 74 gain from its 28-day round trip. The Modified
        // Dietz base is negative (the sell weighs less than the buy), so there is no gainPct; XIRR annualizes +14.8%.
        expectPeriod(
                result, "$.instruments[1].periods['YTD']", "2025-12-31", 0, 0, -74, 74, 0.1480, null, 0.1480, 5.0448);
        // On the closed position's trade dates the December close of the held one is over 31 days old: it counts at
        // 100.
        expectPeriod(
                result, "$.total.periods['YTD']", "2025-12-31", 1050, 2100, 502, 548, 0.1993, 0.3253, 0.3851, 0.3544);
        expectPeriod(
                result, "$.total.periods['ALL']", "2025-11-30", 0, 2100, 1502, 598, 0.2215, 0.3786, 0.4544, 0.3755);

        // The value chart ends each range on the same figures.
        for (String range : List.of("1W", "1M", "YTD", "1Y", "ALL")) {
            Map<String, Object> period = read(result, "$.total.periods['" + range + "']");
            user.get("/api/reports/portfolio-history?range=" + range)
                    .andExpect(jsonPath("$.points[-1].date").value("2026-12-11"))
                    .andExpect(jsonPath("$.points[-1].gain").value(period.get("gain")))
                    .andExpect(jsonPath("$.points[-1].returnOnInvested").value(period.get("returnOnInvested")));
        }
    }

    /** Little money in while the price rises, much more before it falls: the price is up, the user is down. */
    @Test
    void returnOnInvestedIsALossWhenMostMoneyWentInBeforeTheFall() throws Exception {
        long broker = account(user, "Broker", "BROKER", "EUR");
        balance(user, broker, "10000", "2026-01-01");
        Instrument etf = instrument("Mondo", AssetClass.EQUITY);
        trade(user, "BUY", etf, broker, "2026-02-02", "1", "100");
        trade(user, "BUY", etf, broker, "2026-10-01", "10", "1500");
        quote(etf, "120", "120");

        // 11 units at 120 = 1320 against 1600 put in; the price itself went from 100 to 120.
        user.get("/api/reports/performance")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.periods['ALL'].gain").value(-280.00))
                .andExpect(jsonPath("$.total.periods['ALL'].twr").value(0.2000))
                .andExpect(jsonPath("$.total.periods['ALL'].returnOnInvested").value(-0.1750));
    }

    /** What was bought today earns only from its own price, not what the older units had already earned. */
    @Test
    void timeWeightedReturnFollowsThePriceThroughABuyOfToday() throws Exception {
        long broker = account(user, "Broker", "BROKER", "EUR");
        balance(user, broker, "20000", "2026-01-01");
        Instrument etf = instrument("Mondo", AssetClass.EQUITY);
        trade(user, "BUY", etf, broker, "2026-02-02", "1", "100");
        trade(user, "BUY", etf, broker, "2026-12-11", "100", "11000");
        quote(etf, "121", "110");

        user.get("/api/reports/performance")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.periods['ALL'].twr").value(0.2100));
    }

    private static void expectPeriod(
            ResultActions result,
            String path,
            String from,
            double startValue,
            double endValue,
            double netFlow,
            double gain,
            Double returnOnInvested,
            Double gainPct,
            Double twr,
            Double xirr)
            throws Exception {
        result.andExpect(jsonPath(path + ".from").value(from))
                .andExpect(jsonPath(path + ".startValue").value(startValue))
                .andExpect(jsonPath(path + ".endValue").value(endValue))
                .andExpect(jsonPath(path + ".netFlow").value(netFlow))
                .andExpect(jsonPath(path + ".gain").value(gain))
                .andExpect(fraction(path + ".returnOnInvested", returnOnInvested))
                .andExpect(fraction(path + ".gainPct", gainPct))
                .andExpect(fraction(path + ".twr", twr))
                .andExpect(fraction(path + ".xirr", xirr));
    }

    private static ResultMatcher fraction(String path, Double expected) {
        return expected == null
                ? jsonPath(path).value(nullValue())
                : jsonPath(path).value(expected);
    }

    @Test
    void cashFlowCanShowOneAccount() throws Exception {
        long spesa = categoryId("Spesa");
        long stipendio = categoryId("Stipendio");
        long conto = account(user, "Conto", "CHECKING", "EUR");
        long carta = account(user, "Carta", "CHECKING", "EUR");
        income(conto, "2000", "2026-11-27", stipendio);
        expense(conto, "300", "2026-11-05", spesa);
        expense(carta, "40", "2026-11-06", spesa);
        transaction(user, """
                {"date":"2026-11-09","kind":"TRANSFER","amount":500,"fromAccountId":%d,"toAccountId":%d}""".formatted(conto, carta));

        user.get("/api/reports/cash-flow?from=2026-11&to=2026-11&accountId=" + carta)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories[*].name", contains("Spesa")))
                .andExpect(jsonPath("$.totals.incomeTotal").value(0.00))
                .andExpect(jsonPath("$.totals.expenseTotal").value(-40.00));
        user.get("/api/reports/cash-flow?from=2026-11&to=2026-11&accountId=" + conto)
                .andExpect(jsonPath("$.totals.incomeTotal").value(2000.00))
                .andExpect(jsonPath("$.totals.expenseTotal").value(-300.00));
        user.get("/api/reports/cash-flow?from=2026-11&to=2026-11")
                .andExpect(jsonPath("$.totals.expenseTotal").value(-340.00));

        // Someone else's account, or none at all, is not found.
        Api.User other = new Api(mvc).newUser();
        other.get("/api/reports/cash-flow?accountId=" + conto).andExpect(status().isNotFound());
        user.get("/api/reports/cash-flow?accountId=999999999").andExpect(status().isNotFound());
    }

    @Test
    void reportsShowOnlyTheUsersOwnDataAndNeedASession() throws Exception {
        long conto = account(user, "Conto", "CHECKING", "EUR");
        balance(user, conto, "1000", "2026-01-01");
        expense(conto, "10", "2026-12-01", categoryId("Spesa"));
        long broker = account(user, "Broker", "BROKER", "EUR");
        balance(user, broker, "1000", "2026-01-01");
        Instrument etf = instrument("Privato", AssetClass.EQUITY);
        trade(user, "BUY", etf, broker, "2026-02-02", "1", "100");
        quote(etf, "110", "100");
        user.get("/api/reports/net-worth").andExpect(jsonPath("$.total").value(2000.00));

        Api.User other = new Api(mvc).newUser();
        other.get("/api/reports/net-worth")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0.00))
                .andExpect(jsonPath("$.liquidity.accounts", empty()))
                .andExpect(jsonPath("$.investments.marketValue").value(0.00))
                .andExpect(jsonPath("$.allocation", empty()));
        other.get("/api/reports/net-worth/history").andExpect(jsonPath("$.months", empty()));
        other.get("/api/reports/net-worth/history?from=2026-01&to=2026-02").andExpect(jsonPath("$.months", empty()));
        other.get("/api/reports/cash-flow")
                .andExpect(jsonPath("$.categories", empty()))
                .andExpect(jsonPath("$.totals.incomeTotal").value(0.00));
        other.get("/api/reports/performance")
                .andExpect(jsonPath("$.instruments", empty()))
                .andExpect(jsonPath("$.total.periods['ALL'].endValue").value(0.00))
                .andExpect(jsonPath("$.total.periods['ALL'].twr").value(nullValue()));
        Assertions.assertThat(netWorthService.liquidityAt(userId(other), LocalDate.of(2026, 12, 11)))
                .hasValueSatisfying(v -> Assertions.assertThat(v).isEqualByComparingTo("0"));

        for (String path : List.of(
                "/api/reports/net-worth",
                "/api/reports/net-worth/history",
                "/api/reports/cash-flow",
                "/api/reports/performance")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void badRangesAreRejected() throws Exception {
        for (String query : List.of(
                "from=2026-11&to=2026-10",
                "to=2027-01",
                "from=2027-01",
                "from=2000-01",
                "from=2026-13",
                "to=last-month")) {
            user.get("/api/reports/net-worth/history?" + query).andExpect(status().isBadRequest());
        }
        for (String query : List.of("from=2026-11&to=2026-10", "from=2016-01&to=2026-12", "from=26-01")) {
            user.get("/api/reports/cash-flow?" + query).andExpect(status().isBadRequest());
        }
        // A balance in a currency without any FX rate: liquidity is unknown from then on, zero before.
        long pounds = account(user, "Sterline", "CASH", "GBP");
        balance(user, pounds, "100", "2026-06-15");
        long me = userId(user);
        Assertions.assertThat(netWorthService.liquidityAt(me, LocalDate.of(2026, 6, 30)))
                .isEmpty();
        Map<YearMonth, Optional<BigDecimal>> liquidity =
                netWorthService.liquidityAtMonthEnds(me, List.of(YearMonth.of(2026, 5), YearMonth.of(2026, 6)));
        Assertions.assertThat(liquidity.get(YearMonth.of(2026, 5)))
                .hasValueSatisfying(v -> Assertions.assertThat(v).isEqualByComparingTo("0"));
        Assertions.assertThat(liquidity.get(YearMonth.of(2026, 6))).isEmpty();
        Assertions.assertThat(netWorthService.liquidityAtMonthEnds(me, List.of()))
                .isEmpty();

        // 240 months of history and 120 of cash flow are the limits.
        user.get("/api/reports/net-worth/history?from=2007-01&to=2026-12").andExpect(status().isOk());
        user.get("/api/reports/cash-flow?from=2017-01&to=2026-12").andExpect(status().isOk());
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
