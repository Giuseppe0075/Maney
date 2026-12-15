package com.giuseppesica.maney.investments;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.investments.dto.TradeRequest;
import com.giuseppesica.maney.investments.model.TradeSide;
import com.giuseppesica.maney.investments.service.ImportedTrade;
import com.giuseppesica.maney.investments.service.Oversell;
import com.giuseppesica.maney.investments.service.TradeService;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import com.giuseppesica.maney.ledger.model.TransactionRepository;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.FxRate;
import com.giuseppesica.maney.marketdata.model.FxRateRepository;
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
import java.time.LocalDate;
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
 * Trades and holdings through the API, against a real Postgres. Instruments, quotes and FX rates are seeded with the
 * repositories (the instrument catalog is global, so every test uses fresh ISINs).
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class InvestmentsIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentRepository instruments;

    @Autowired
    private InstrumentQuoteRepository quotes;

    @Autowired
    private FxRateRepository fxRates;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private TransactionRepository transactions;

    @Autowired
    private TradeService tradeService;

    private Api.User user;

    @BeforeEach
    void newUser() throws Exception {
        user = new Api(mvc).newUser();
    }

    private long account(Api.User owner, String name, String currency) throws Exception {
        return id(owner.post("/api/accounts", """
                        {"name":"%s","type":"BROKER","currency":"%s"}""".formatted(name, currency)).andExpect(status().isCreated()));
    }

    /** Saved as the server would, and added to the user's list with the tax rate. */
    private Instrument instrument(String name, String currency, AssetClass assetClass, String taxRate)
            throws Exception {
        Instrument instrument = new Instrument(TestIsins.next(), name, currency, assetClass);
        instrument.setSymbol(name.toUpperCase().replace(' ', '_'));
        Instrument saved = instruments.save(instrument);
        user.addInstrument(saved.getIsin(), taxRate, null);
        return saved;
    }

    private long instrument(String name) throws Exception {
        return instrument(name, "EUR", AssetClass.EQUITY, "0.26").getId();
    }

    private void quote(Instrument instrument, String price, String previousClose, String quotedAt) {
        InstrumentQuote quote = new InstrumentQuote(instrument.getId());
        quote.setPrice(new BigDecimal(price));
        quote.setCurrency(instrument.getCurrency());
        quote.setPreviousClose(previousClose == null ? null : new BigDecimal(previousClose));
        quote.setQuotedAt(Instant.parse(quotedAt));
        quote.setFetchedAt(Instant.parse(quotedAt).plusSeconds(30));
        quote.setSource("test");
        quotes.save(quote);
    }

    private static String trade(
            String side,
            long instrumentId,
            long accountId,
            String date,
            String quantity,
            String amount,
            String fees,
            String taxes) {
        return """
                {"date":"%s","side":"%s","instrumentId":%d,"accountId":%d,"quantity":%s,"amount":%s,"fees":%s,"taxes":%s}""".formatted(date, side, instrumentId, accountId, quantity, amount, fees, taxes);
    }

    private static String buy(long instrumentId, long accountId, String date, String quantity, String amount) {
        return trade("BUY", instrumentId, accountId, date, quantity, amount, null, null);
    }

    private static String sell(long instrumentId, long accountId, String date, String quantity, String amount) {
        return trade("SELL", instrumentId, accountId, date, quantity, amount, null, null);
    }

    private long create(Api.User owner, String json) throws Exception {
        return id(owner.post("/api/trades", json).andExpect(status().isCreated()));
    }

    private void expectBalance(long accountId, double balance) throws Exception {
        user.get("/api/accounts/" + accountId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(balance));
    }

    private static long transactionId(ResultActions trade) throws Exception {
        return ((Number) read(trade, "$.transactionId")).longValue();
    }

    @Test
    void buysAndSellsMoveCashButAreNeitherIncomeNorExpense() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long etf = instrument("Mondo");

        ResultActions bought = user.post("/api/trades", """
                        {"date":"2026-01-10","side":"BUY","instrumentId":%d,"accountId":%d,"quantity":10.5,
                         "amount":1000.00,"fees":1.50,"note":" Piano mensile "}""".formatted(etf, broker))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.side").value("BUY"))
                .andExpect(jsonPath("$.date").value("2026-01-10"))
                .andExpect(jsonPath("$.instrumentId").value(etf))
                .andExpect(jsonPath("$.accountId").value(broker))
                .andExpect(jsonPath("$.quantity").value(10.5))
                .andExpect(jsonPath("$.amount").value(1000.00))
                .andExpect(jsonPath("$.fees").value(1.50))
                .andExpect(jsonPath("$.taxes").value(0.00))
                .andExpect(jsonPath("$.unitPrice").value(95.2381))
                .andExpect(jsonPath("$.cashAmount").value(1001.50))
                .andExpect(jsonPath("$.note").value("Piano mensile"));
        user.get("/api/accounts").andExpect(jsonPath("$[0].balance").value(-1001.50));
        user.get("/api/transactions/" + transactionId(bought))
                .andExpect(jsonPath("$.kind").value("BUY"))
                .andExpect(jsonPath("$.fromAccountId").value(broker))
                .andExpect(jsonPath("$.amount").value(1001.50))
                .andExpect(jsonPath("$.counted").value(false))
                .andExpect(jsonPath("$.categoryId").value(nullValue()))
                .andExpect(jsonPath("$.note").value("Piano mensile"));

        ResultActions sold = user.post(
                        "/api/trades", trade("SELL", etf, broker, "2026-02-10", "4", "480", "1", "20.54"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cashAmount").value(458.46))
                .andExpect(jsonPath("$.unitPrice").value(120.0));
        expectBalance(broker, -543.04);
        user.get("/api/transactions/" + transactionId(sold))
                .andExpect(jsonPath("$.kind").value("SELL"))
                .andExpect(jsonPath("$.toAccountId").value(broker))
                .andExpect(jsonPath("$.counted").value(false));
        user.get("/api/transactions?kind=BUY")
                .andExpect(jsonPath("$.totalItems").value(1));
    }

    @Test
    void aTradeWithoutAccountMovesNoMoneyButBuildsThePosition() throws Exception {
        long etf = instrument("Senza conto");
        long broker = account(user, "Broker", "EUR");
        ResultActions bought = user.post("/api/trades", """
                        {"date":"2026-01-10","side":"BUY","instrumentId":%d,"quantity":2,"amount":200,"fees":1}""".formatted(etf))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accountId").value(nullValue()))
                .andExpect(jsonPath("$.cashAmount").value(201.0));
        long tradeId = id(bought);
        long transactionId = transactionId(bought);
        user.post("/api/trades", """
                        {"date":"2026-01-12","side":"SELL","instrumentId":%d,"quantity":1,"amount":110,"fees":1,"taxes":2}""".formatted(etf))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cashAmount").value(107.0));

        user.get("/api/holdings")
                .andExpect(jsonPath("$.positions[?(@.instrumentId == " + etf + ")].quantity", contains(1)));
        user.get("/api/trades").andExpect(jsonPath("$.totalItems").value(2));
        // Not a movement: neither listed nor readable as one.
        user.get("/api/transactions").andExpect(jsonPath("$.totalItems").value(0));
        user.get("/api/transactions/" + transactionId).andExpect(status().isNotFound());

        // Choosing an account later takes the money out of it, and going back to none puts it back.
        user.put("/api/trades/" + tradeId, buy(etf, broker, "2026-01-10", "2", "200"))
                .andExpect(jsonPath("$.accountId").value(broker));
        expectBalance(broker, -200);
        user.put("/api/trades/" + tradeId, """
                        {"date":"2026-01-10","side":"BUY","instrumentId":%d,"quantity":2,"amount":200}""".formatted(etf))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(nullValue()));
        expectBalance(broker, 0);
        user.get("/api/transactions").andExpect(jsonPath("$.totalItems").value(0));

        user.delete("/api/trades/" + tradeId).andExpect(status().isConflict()); // the sell would be uncovered
    }

    @Test
    void tradeTransactionsNameTheirTrade() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long etf = instrument("Linked");
        ResultActions bought = user.post("/api/trades", buy(etf, broker, "2026-01-10", "2", "200"))
                .andExpect(status().isCreated());
        ResultActions sold = user.post("/api/trades", sell(etf, broker, "2026-01-12", "1", "120"))
                .andExpect(status().isCreated());
        long expense = id(user.post("/api/transactions", """
                        {"date":"2026-01-11","kind":"EXPENSE","amount":5,"fromAccountId":%d}""".formatted(broker)).andExpect(status().isCreated()));

        user.get("/api/transactions")
                .andExpect(jsonPath("$.items[*].id", contains((int) transactionId(sold), (int) expense, (int)
                        transactionId(bought))))
                .andExpect(jsonPath("$.items[0].tradeId").value(id(sold)))
                .andExpect(jsonPath("$.items[1].tradeId").value(nullValue()))
                .andExpect(jsonPath("$.items[2].tradeId").value(id(bought)));
        user.get("/api/transactions/" + transactionId(bought))
                .andExpect(jsonPath("$.tradeId").value(id(bought)));
        user.get("/api/transactions/" + expense).andExpect(jsonPath("$.tradeId").value(nullValue()));
        user.put("/api/transactions/" + expense, """
                        {"date":"2026-01-11","kind":"EXPENSE","amount":6,"fromAccountId":%d}""".formatted(broker))
                .andExpect(jsonPath("$.tradeId").value(nullValue()));
    }

    @Test
    void aSellCannotExceedWhatIsHeldOnItsDate() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long etf = instrument("Oversell");
        create(user, buy(etf, broker, "2026-01-10", "5", "500"));

        user.post("/api/trades", sell(etf, broker, "2026-01-20", "5.00000001", "600"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OVERSELL"))
                .andExpect(jsonPath("$.detail")
                        .value("The sell of 5.00000001 on 2026-01-20 exceeds the 5 held at that date"));
        user.post("/api/trades", sell(etf, broker, "2026-01-09", "1", "100")).andExpect(status().isBadRequest());
        expectBalance(broker, -500.00);
        user.get("/api/trades").andExpect(jsonPath("$.totalItems").value(1));

        create(user, sell(etf, broker, "2026-01-20", "5", "600"));
        user.post("/api/trades", sell(etf, broker, "2026-01-21", "0.1", "10")).andExpect(status().isBadRequest());
        expectBalance(broker, 100.00);
    }

    @Test
    void deletingABuyThatALaterSellNeedsIsAConflict() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long etf = instrument("Delete");
        ResultActions first = user.post("/api/trades", buy(etf, broker, "2026-01-10", "3", "300"))
                .andExpect(status().isCreated());
        long firstBuy = id(first);
        create(user, buy(etf, broker, "2026-01-15", "3", "330"));
        long sell = create(user, sell(etf, broker, "2026-02-01", "5", "600"));

        user.delete("/api/trades/" + firstBuy)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OVERSELL"));
        expectBalance(broker, -30.00);

        user.delete("/api/trades/" + sell).andExpect(status().isNoContent());
        user.delete("/api/trades/" + firstBuy).andExpect(status().isNoContent());
        user.get("/api/trades/" + firstBuy).andExpect(status().isNotFound());
        user.get("/api/transactions/" + transactionId(first)).andExpect(status().isNotFound());
        expectBalance(broker, -330.00);
    }

    @Test
    void editingATradeRechecksTheHistory() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long etf = instrument("Edit");
        long other = instrument("Edit other");
        long buy = create(user, buy(etf, broker, "2026-01-10", "10", "1000"));
        long sell = create(user, sell(etf, broker, "2026-02-01", "6", "700"));

        user.put("/api/trades/" + buy, buy(etf, broker, "2026-01-10", "5", "1000"))
                .andExpect(status().isBadRequest());
        user.put("/api/trades/" + buy, buy(etf, broker, "2026-02-05", "10", "1000"))
                .andExpect(status().isBadRequest());
        // Moving the buy to another instrument would leave the sell uncovered.
        user.put("/api/trades/" + buy, buy(other, broker, "2026-01-10", "10", "1000"))
                .andExpect(status().isBadRequest());
        user.put("/api/trades/" + sell, sell(other, broker, "2026-02-01", "6", "700"))
                .andExpect(status().isBadRequest());
        expectBalance(broker, -300.00);

        user.put("/api/trades/" + buy, trade("BUY", etf, broker, "2026-01-10", "10", "900", "2", null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cashAmount").value(902.00))
                .andExpect(jsonPath("$.unitPrice").value(90.0));
        user.put("/api/trades/" + sell, trade("SELL", etf, broker, "2026-02-01", "6", "650", "1", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cashAmount").value(644.00));
        expectBalance(broker, -258.00);
        user.get("/api/trades/" + sell)
                .andExpect(jsonPath("$.amount").value(650.00))
                .andExpect(jsonPath("$.taxes").value(5.00));
    }

    @Test
    void tradeTransactionsCanOnlyBeChangedFromTheTrades() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long etf = instrument("Ledger");
        long transaction = transactionId(user.post("/api/trades", buy(etf, broker, "2026-01-10", "1", "100"))
                .andExpect(status().isCreated()));

        user.put("/api/transactions/" + transaction, """
                        {"date":"2026-01-10","kind":"EXPENSE","amount":1,"fromAccountId":%d}""".formatted(broker))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRADE_TRANSACTION"));
        user.delete("/api/transactions/" + transaction)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRADE_TRANSACTION"));
        user.post("/api/transactions", """
                        {"date":"2026-01-10","kind":"BUY","amount":1,"fromAccountId":%d}""".formatted(broker))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TRADE_KIND"));
        expectBalance(broker, -100.00);
    }

    @Test
    void tradeRules() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long dollars = account(user, "Dollari", "USD");
        long etf = instrument("Rules");
        create(user, buy(etf, broker, "2026-01-10", "1", "10"));

        user.post("/api/trades", buy(etf, dollars, "2026-01-10", "1", "10"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TRADE_CURRENCY"));
        user.post("/api/trades", trade("BUY", etf, broker, "2026-01-10", "1", "10", "0", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TAXES_ON_BUY"));
        user.post("/api/trades", trade("SELL", etf, broker, "2026-01-11", "1", "10", "5", "5"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COSTS_EXCEED_AMOUNT"));
        user.post("/api/trades", buy(etf, broker, "2026-01-10", "0", "10"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.quantity").exists());
        user.post("/api/trades", buy(etf, broker, "2026-01-10", "1", "-10"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.amount").exists());
        user.post("/api/trades", buy(etf, broker, "2026-01-10", "0.000000001", "10"))
                .andExpect(status().isBadRequest());
        user.post("/api/trades", trade("BUY", etf, broker, "2026-01-10", "1", "10", "-1", null))
                .andExpect(status().isBadRequest());
        user.post("/api/trades", """
                        {"date":"2026-01-10","side":"BUY","accountId":%d,"quantity":1,"amount":10}""".formatted(broker))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.instrumentId").exists());
        user.post("/api/trades", """
                        {"date":"2026-01-10","side":"BUY","instrumentId":%d,"accountId":%d,"quantity":1,"amount":10,
                         "note":"%s"}""".formatted(etf, broker, "x".repeat(256)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.note").exists());
        user.post("/api/trades", buy(Long.MAX_VALUE, broker, "2026-01-10", "1", "10"))
                .andExpect(status().isNotFound());
        String future = LocalDate.now().plusDays(2).toString();
        user.post("/api/trades", buy(etf, broker, future, "1", "10"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FUTURE_TRADE"))
                .andExpect(jsonPath("$.detail").value("A trade cannot be in the future"));

        expectBalance(broker, -10.00);
    }

    @Test
    void anotherUsersTradesAndAccountsAreNotFound() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long etf = instrument("Private");
        long trade = create(user, buy(etf, broker, "2026-01-10", "2", "200"));

        Api.User other = new Api(mvc).newUser();
        long otherBroker = account(other, "Suo", "EUR");

        other.get("/api/trades/" + trade).andExpect(status().isNotFound());
        other.put("/api/trades/" + trade, buy(etf, otherBroker, "2026-01-10", "1", "100"))
                .andExpect(status().isNotFound());
        other.delete("/api/trades/" + trade).andExpect(status().isNotFound());
        other.post("/api/trades", buy(etf, broker, "2026-01-10", "1", "100")).andExpect(status().isNotFound());
        other.get("/api/trades").andExpect(jsonPath("$.totalItems").value(0));
        other.get("/api/trades?accountId=" + broker)
                .andExpect(jsonPath("$.totalItems").value(0));
        other.get("/api/holdings").andExpect(jsonPath("$.positions", hasSize(0)));
        // Not in the other user's instruments: it cannot be traded.
        other.post("/api/trades", buy(etf, otherBroker, "2026-01-10", "1", "100"))
                .andExpect(status().isNotFound());
        // Another user's holdings never cover this user's sells.
        other.addInstrument(instruments.findById(etf).orElseThrow().getIsin());
        create(other, buy(etf, otherBroker, "2026-01-01", "100", "10000"));
        user.post("/api/trades", sell(etf, broker, "2026-02-01", "3", "300")).andExpect(status().isBadRequest());

        expectBalance(broker, -200.00);
        user.get("/api/trades/" + trade).andExpect(status().isOk());
    }

    @Test
    void theListIsFilteredAndPaged() throws Exception {
        long first = account(user, "Primo", "EUR");
        long second = account(user, "Secondo", "EUR");
        long x = instrument("List X");
        long y = instrument("List Y");
        create(user, buy(x, first, "2026-01-01", "1", "100"));
        create(user, buy(y, second, "2026-01-05", "1", "100"));
        create(user, buy(x, second, "2026-02-01", "1", "100"));
        create(user, sell(x, first, "2026-03-01", "1.5", "160"));

        user.get("/api/trades?size=2")
                .andExpect(jsonPath("$.totalItems").value(4))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[*].date", contains("2026-03-01", "2026-02-01")));
        user.get("/api/trades?size=2&page=1")
                .andExpect(jsonPath("$.items[*].date", contains("2026-01-05", "2026-01-01")));
        user.get("/api/trades?instrumentId=" + x)
                .andExpect(jsonPath("$.totalItems").value(3));
        user.get("/api/trades?accountId=" + second)
                .andExpect(jsonPath("$.items[*].date", contains("2026-02-01", "2026-01-05")));
        user.get("/api/trades?from=2026-01-02&to=2026-02-28")
                .andExpect(jsonPath("$.items[*].date", contains("2026-02-01", "2026-01-05")));
    }

    @Test
    void holdingsValueThePositionsInEuro() throws Exception {
        long broker = account(user, "Broker", "EUR");
        Instrument world = instrument("A World", "EUR", AssetClass.EQUITY, "0.26");
        Instrument sp500 = instrument("B S&P 500", "GBP", AssetClass.EQUITY, "0.26");
        Instrument unquoted = instrument("C Unquoted", "EUR", AssetClass.EQUITY, "0.26");
        Instrument exotic = instrument("D Exotic", "ZZZ", AssetClass.OTHER, "0.26");
        Instrument bond = instrument("E Bond", "EUR", AssetClass.BOND, "0.125");
        quote(world, "100.00", "98.00", "2026-03-02T15:00:00Z");
        quote(sp500, "80.00", "79.00", "2026-03-02T16:00:00Z");
        quote(exotic, "10.00", "9.00", "2026-02-27T10:00:00Z");
        quote(bond, "50.00", null, "2026-03-02T15:00:00Z");
        // The quote is converted at the rate of its date (or the last one before it), never a later one.
        fxRates.save(new FxRate(LocalDate.parse("2026-02-27"), "GBP", new BigDecimal("0.80")));
        fxRates.save(new FxRate(LocalDate.parse("2026-03-02"), "GBP", new BigDecimal("0.85")));
        fxRates.save(new FxRate(LocalDate.parse("2026-03-03"), "GBP", new BigDecimal("0.90")));

        create(user, trade("BUY", world.getId(), broker, "2026-01-10", "10", "900", "2", null));
        create(user, trade("BUY", world.getId(), broker, "2026-02-10", "10", "1100", "2", null));
        create(user, trade("SELL", world.getId(), broker, "2026-03-01", "5", "600", "1", "10"));
        create(user, buy(sp500.getId(), broker, "2026-01-15", "10", "800"));
        create(user, buy(unquoted.getId(), broker, "2026-02-01", "4", "400"));
        create(user, buy(exotic.getId(), broker, "2026-01-20", "1", "50"));
        create(user, buy(bond.getId(), broker, "2026-01-05", "2", "100"));
        create(user, trade("SELL", bond.getId(), broker, "2026-02-05", "2", "110", "0", "1.25"));

        user.get("/api/holdings")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.lastQuoteAt").value("2026-03-02T16:00:00Z"))
                .andExpect(jsonPath("$.positions[*].name", contains("A World", "B S&P 500", "C Unquoted", "D Exotic")))
                // EUR quote: 20 bought for 2004 (average 100.2), 5 sold for 501 of cost, realizing 599 - 501.
                .andExpect(jsonPath("$.positions[0].isin").value(world.getIsin()))
                .andExpect(jsonPath("$.positions[0].assetClass").value("EQUITY"))
                .andExpect(jsonPath("$.positions[0].quantity").value(15))
                .andExpect(jsonPath("$.positions[0].averageCost").value(100.2))
                .andExpect(jsonPath("$.positions[0].costBasis").value(1503.00))
                .andExpect(jsonPath("$.positions[0].quotePrice").value(100.0))
                .andExpect(jsonPath("$.positions[0].quoteCurrency").value("EUR"))
                .andExpect(jsonPath("$.positions[0].price").value(100.0))
                .andExpect(jsonPath("$.positions[0].marketValue").value(1500.00))
                .andExpect(jsonPath("$.positions[0].unrealizedGain").value(-3.00))
                .andExpect(jsonPath("$.positions[0].unrealizedGainPct").value(-0.20))
                .andExpect(jsonPath("$.positions[0].estimatedTax").value(0.00))
                .andExpect(jsonPath("$.positions[0].netGain").value(-3.00))
                .andExpect(jsonPath("$.positions[0].dayChange").value(30.00))
                .andExpect(jsonPath("$.positions[0].dayChangePct").value(2.04))
                .andExpect(jsonPath("$.positions[0].realizedGain").value(98.00))
                .andExpect(jsonPath("$.positions[0].realizedTaxes").value(10.00))
                .andExpect(jsonPath("$.positions[0].weightPct").value(61.45))
                // GBP quote at 0.85 GBP per EUR: 80 GBP = 94.1176 EUR.
                .andExpect(jsonPath("$.positions[1].quotePrice").value(80.0))
                .andExpect(jsonPath("$.positions[1].quoteCurrency").value("GBP"))
                .andExpect(jsonPath("$.positions[1].quotedAt").value("2026-03-02T16:00:00Z"))
                .andExpect(jsonPath("$.positions[1].price").value(94.1176))
                .andExpect(jsonPath("$.positions[1].marketValue").value(941.18))
                .andExpect(jsonPath("$.positions[1].unrealizedGain").value(141.18))
                .andExpect(jsonPath("$.positions[1].unrealizedGainPct").value(17.65))
                .andExpect(jsonPath("$.positions[1].estimatedTax").value(36.71))
                .andExpect(jsonPath("$.positions[1].netGain").value(104.47))
                // The previous close (79 GBP) converts at its own day's rate, Friday's 0.80: 987.50 EUR. The price rose
                // in GBP, but the position lost in EUR.
                .andExpect(jsonPath("$.positions[1].dayChange").value(-46.32))
                .andExpect(jsonPath("$.positions[1].dayChangePct").value(-4.69))
                .andExpect(jsonPath("$.positions[1].weightPct").value(38.55))
                // No quote: no value.
                .andExpect(jsonPath("$.positions[2].costBasis").value(400.00))
                .andExpect(jsonPath("$.positions[2].averageCost").value(100.0))
                .andExpect(jsonPath("$.positions[2].quotePrice").value(nullValue()))
                .andExpect(jsonPath("$.positions[2].price").value(nullValue()))
                .andExpect(jsonPath("$.positions[2].marketValue").value(nullValue()))
                .andExpect(jsonPath("$.positions[2].unrealizedGain").value(nullValue()))
                .andExpect(jsonPath("$.positions[2].estimatedTax").value(nullValue()))
                .andExpect(jsonPath("$.positions[2].weightPct").value(nullValue()))
                // A quote but no FX rate for its currency: no value either.
                .andExpect(jsonPath("$.positions[3].quotePrice").value(10.0))
                .andExpect(jsonPath("$.positions[3].price").value(nullValue()))
                .andExpect(jsonPath("$.positions[3].marketValue").value(nullValue()))
                .andExpect(jsonPath("$.positions[3].dayChange").value(nullValue()))
                // Only the cost that has a value: the 450 of the two unvalued positions is apart.
                .andExpect(jsonPath("$.totals.costBasis").value(2303.00))
                .andExpect(jsonPath("$.totals.unvaluedCostBasis").value(450.00))
                .andExpect(jsonPath("$.totals.missingPrices").value(2))
                .andExpect(jsonPath("$.totals.marketValue").value(2441.18))
                .andExpect(jsonPath("$.totals.unrealizedGain").value(138.18))
                // Relative to the cost basis.
                .andExpect(jsonPath("$.totals.unrealizedGainPct").value(6.00))
                .andExpect(jsonPath("$.totals.estimatedTax").value(36.71))
                .andExpect(jsonPath("$.totals.netGain").value(101.47))
                .andExpect(jsonPath("$.totals.dayChange").value(-16.32))
                // World's 3.00 loss is left for future gains on ETCs and shares (it cannot offset an ETF gain).
                .andExpect(jsonPath("$.totals.offsettableLosses").value(3.00))
                .andExpect(jsonPath("$.totals.lossTaxCredit").value(0.78))
                // The closed bond is not listed, but its realized gain still counts in the total.
                .andExpect(jsonPath("$.totals.realizedGain").value(108.00));

        user.get("/api/holdings?includeClosed=true")
                .andExpect(jsonPath(
                        "$.positions[*].name", contains("A World", "B S&P 500", "C Unquoted", "D Exotic", "E Bond")))
                .andExpect(jsonPath("$.positions[4].quantity").value(0))
                .andExpect(jsonPath("$.positions[4].averageCost").value(nullValue()))
                .andExpect(jsonPath("$.positions[4].costBasis").value(0.00))
                .andExpect(jsonPath("$.positions[4].marketValue").value(0.00))
                .andExpect(jsonPath("$.positions[4].realizedGain").value(10.00))
                .andExpect(jsonPath("$.positions[4].realizedTaxes").value(1.25))
                .andExpect(jsonPath("$.positions[4].weightPct").value(0.00))
                .andExpect(jsonPath("$.totals.marketValue").value(2441.18))
                .andExpect(jsonPath("$.totals.realizedGain").value(108.00));

        // No opening balance: the broker is down by what the buys cost, net of what the sells returned.
        expectBalance(broker, -(902 + 1102 - 589 + 800 + 400 + 50 + 100 - 108.75));
    }

    @Test
    void quotesAreConvertedAtTheRateOfTheirRomeDateOrTheLastOneBefore() throws Exception {
        long broker = account(user, "Broker", "EUR");
        // Fake currencies, so no other test's rates interfere. 2026-03-06 is a Friday.
        Instrument saturday = instrument("Saturday", "XSA", AssetClass.EQUITY, "0.26");
        Instrument midnight = instrument("Midnight", "XRO", AssetClass.EQUITY, "0.26");
        fxRates.save(new FxRate(LocalDate.parse("2026-03-06"), "XSA", new BigDecimal("2")));
        fxRates.save(new FxRate(LocalDate.parse("2026-03-09"), "XSA", new BigDecimal("5")));
        fxRates.save(new FxRate(LocalDate.parse("2026-03-05"), "XRO", new BigDecimal("2")));
        fxRates.save(new FxRate(LocalDate.parse("2026-03-06"), "XRO", new BigDecimal("4")));
        // A Saturday quote has only Friday's rate; 23:30Z on the 5th is already the 6th in Rome.
        quote(saturday, "10", null, "2026-03-07T12:00:00Z");
        quote(midnight, "10", null, "2026-03-05T23:30:00Z");
        create(user, buy(saturday.getId(), broker, "2026-01-10", "1", "1"));
        create(user, buy(midnight.getId(), broker, "2026-01-10", "1", "1"));

        user.get("/api/holdings")
                .andExpect(jsonPath("$.positions[*].name", contains("Midnight", "Saturday")))
                .andExpect(jsonPath("$.positions[0].price").value(2.5))
                .andExpect(jsonPath("$.positions[1].price").value(5.0))
                .andExpect(jsonPath("$.positions[1].marketValue").value(5.00));
    }

    @Test
    void tradesOnTheSameDayApplyInEntryOrder() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long etf = instrument("Same day");
        long other = instrument("Same day other");

        create(user, buy(etf, broker, "2026-03-02", "2", "200"));
        create(user, sell(etf, broker, "2026-03-02", "2", "210"));
        user.get("/api/holdings?includeClosed=true")
                .andExpect(jsonPath("$.positions[0].quantity").value(0))
                .andExpect(jsonPath("$.positions[0].realizedGain").value(10.00));

        // A sell entered before the same day's buy comes first, so it is not covered.
        user.post("/api/trades", sell(other, broker, "2026-03-02", "1", "100")).andExpect(status().isBadRequest());
    }

    @Test
    void fractionalShareAmountsKeepFourDecimals() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long etf = instrument("Frazionato");

        long id =
                id(user.post("/api/trades", trade("BUY", etf, broker, "2026-01-10", "0.0125", "3.2133", "0.0001", null))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.amount").value(3.2133))
                        .andExpect(jsonPath("$.fees").value(0.0001))
                        .andExpect(jsonPath("$.cashAmount").value(3.2134))
                        .andExpect(jsonPath("$.unitPrice").value(257.064)));
        user.get("/api/trades/" + id).andExpect(jsonPath("$.amount").value(3.2133));
        expectBalance(broker, -3.21); // the posting keeps -3.2134; balances are shown in cents

        user.post("/api/trades", buy(etf, broker, "2026-01-10", "1", "3.21335"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.amount").exists());
        user.post("/api/trades", buy(etf, broker, "2026-01-10", "1", "10"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(10.00));
    }

    @Test
    void amountsAreCappedSoTheCashPostingFits() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long etf = instrument("Big");

        user.post("/api/trades", buy(etf, broker, "2026-01-10", "1", "12345678901234"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.amount").exists());
        user.post(
                        "/api/trades",
                        trade("BUY", etf, broker, "2026-01-10", "1", "9999999999999.99", "9999999999999.99", null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cashAmount").value(19999999999999.98));
    }

    @Test
    void importedTradesKeepTheirKeysAndOversellsAreReportedNotThrown() throws Exception {
        long broker = account(user, "Broker", "EUR");
        long userId = accounts.findById(broker).orElseThrow().getUserId();
        long etf = instrument("Imported");
        long other = instrument("Imported other");

        List<Long> transactionIds = tradeService.importTrades(
                userId,
                List.of(
                        imported(etf, broker, TradeSide.BUY, "2026-01-10", "2", "k1"),
                        imported(etf, broker, TradeSide.SELL, "2026-01-20", "3", "k2"),
                        imported(other, broker, TradeSide.BUY, "2026-01-15", "1", "k3"),
                        imported(etf, broker, TradeSide.SELL, "2026-01-25", "1", "k4")));

        assertThat(transactionIds).hasSize(4);
        assertThat(transactions.findImportKeys(userId)).containsExactlyInAnyOrder("k1", "k2", "k3", "k4");
        user.get("/api/transactions/" + transactionIds.get(2))
                .andExpect(jsonPath("$.kind").value("BUY"))
                .andExpect(jsonPath("$.imported").value(true));
        // After the first oversell the walk goes on with nothing held, so the later sell is reported too.
        assertThat(tradeService.oversells(userId, List.of(etf, other)))
                .containsExactly(
                        new Oversell(
                                transactionIds.get(1),
                                LocalDate.parse("2026-01-20"),
                                new BigDecimal("3"),
                                new BigDecimal("2")),
                        new Oversell(
                                transactionIds.get(3),
                                LocalDate.parse("2026-01-25"),
                                new BigDecimal("1"),
                                new BigDecimal("0")));
        assertThat(tradeService.oversells(userId, List.of(other))).isEmpty();
        // Holdings never fail on such a history.
        user.get("/api/holdings?includeClosed=true").andExpect(status().isOk());

        assertThatThrownBy(() -> tradeService.importTrades(
                        userId,
                        List.of(new ImportedTrade(
                                new TradeRequest(
                                        LocalDate.parse("2026-01-10"),
                                        TradeSide.BUY,
                                        etf,
                                        broker,
                                        BigDecimal.ZERO,
                                        BigDecimal.TEN,
                                        null,
                                        null,
                                        null),
                                "k5"))))
                .isInstanceOf(BadRequestException.class)
                .hasMessageStartingWith("Trade 1: quantity");
    }

    private static ImportedTrade imported(
            long instrumentId, long accountId, TradeSide side, String date, String quantity, String key) {
        return new ImportedTrade(
                new TradeRequest(
                        LocalDate.parse(date),
                        side,
                        instrumentId,
                        accountId,
                        new BigDecimal(quantity),
                        new BigDecimal("100"),
                        null,
                        null,
                        null),
                key);
    }

    @Test
    void holdingsOfAUserWithoutTradesAreEmpty() throws Exception {
        user.get("/api/holdings")
                .andExpect(jsonPath("$.positions", hasSize(0)))
                .andExpect(jsonPath("$.lastQuoteAt").value(nullValue()))
                .andExpect(jsonPath("$.totals.costBasis").value(0.00))
                .andExpect(jsonPath("$.totals.marketValue").value(nullValue()));
    }
}
