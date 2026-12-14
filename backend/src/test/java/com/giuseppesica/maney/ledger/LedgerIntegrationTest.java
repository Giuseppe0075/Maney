package com.giuseppesica.maney.ledger;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** Accounts, transactions and tags through the API, against a real Postgres. */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class LedgerIntegrationTest {

    @Autowired
    private MockMvc mvc;

    private Api.User user;

    @BeforeEach
    void newUser() throws Exception {
        user = new Api(mvc).newUser();
    }

    private long account(Api.User owner, String name, String currency) throws Exception {
        return id(owner.post("/api/accounts", """
                        {"name":"%s","type":"CHECKING","currency":"%s"}""".formatted(name, currency)).andExpect(status().isCreated()));
    }

    private long transaction(Api.User owner, String json) throws Exception {
        return id(owner.post("/api/transactions", json).andExpect(status().isCreated()));
    }

    private static String expense(long from, String amount, String date) {
        return """
                {"date":"%s","kind":"EXPENSE","amount":%s,"fromAccountId":%d}""".formatted(date, amount, from);
    }

    private void expectBalance(long accountId, String balance) throws Exception {
        user.get("/api/accounts/" + accountId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(Double.parseDouble(balance)));
    }

    @Test
    void balancesAreTheSumOfTheTransactions() throws Exception {
        long bank = account(user, "Revolut", "EUR");
        long broker = account(user, "Trade Republic", "EUR");

        user.post("/api/accounts/" + bank + "/balance", """
                        {"balance":1000.00,"date":"2026-01-01"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(1000.00));
        long groceries = transaction(user, expense(bank, "55.65", "2026-01-05"));
        transaction(user, """
                {"date":"2026-01-27","kind":"INCOME","amount":2000,"toAccountId":%d}""".formatted(bank));
        long transfer = transaction(user, """
                {"date":"2026-01-28","kind":"TRANSFER","amount":500,"fromAccountId":%d,"toAccountId":%d}""".formatted(bank, broker));
        expectBalance(bank, "2444.35");
        expectBalance(broker, "500.00");

        user.put("/api/transactions/" + groceries, expense(bank, "60.00", "2026-01-05"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(60.00));
        expectBalance(bank, "2440.00");

        user.delete("/api/transactions/" + transfer).andExpect(status().isNoContent());
        expectBalance(bank, "2940.00");
        expectBalance(broker, "0.00");

        // Reconciling adds an adjustment for the difference, which never counts as income. It gets no generated
        // note: the UI labels adjustments in the user's language.
        user.post("/api/accounts/" + bank + "/balance", """
                        {"balance":3000.00,"date":"2026-02-01"}""")
                .andExpect(jsonPath("$.balance").value(3000.00));
        user.get("/api/transactions?kind=ADJUSTMENT")
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].amount").value(60.00))
                .andExpect(jsonPath("$.items[0].toAccountId").value(bank))
                .andExpect(jsonPath("$.items[0].counted").value(false))
                .andExpect(jsonPath("$.items[0].note", nullValue()))
                .andExpect(jsonPath("$.items[1].note", nullValue()))
                .andExpect(jsonPath("$.items[0].tradeId", nullValue()));

        user.get("/api/accounts")
                .andExpect(jsonPath("$[*].name", contains("Revolut", "Trade Republic")))
                .andExpect(jsonPath("$[0].balance").value(3000.00));
    }

    @Test
    void eachKindUsesTheRightAccounts() throws Exception {
        long eur = account(user, "Conto", "EUR");
        long eur2 = account(user, "Risparmi", "EUR");
        long usd = account(user, "Dollari", "USD");

        user.post("/api/transactions", """
                        {"date":"2026-01-01","kind":"EXPENSE","amount":10,"fromAccountId":%d,"toAccountId":%d}""".formatted(eur, eur2)).andExpect(status().isBadRequest());
        user.post("/api/transactions", """
                        {"date":"2026-01-01","kind":"INCOME","amount":10,"fromAccountId":%d}""".formatted(eur)).andExpect(status().isBadRequest());
        user.post("/api/transactions", """
                        {"date":"2026-01-01","kind":"TRANSFER","amount":10,"fromAccountId":%d,"toAccountId":%d}""".formatted(eur, eur))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Source and destination accounts must be different"));
        user.post("/api/transactions", """
                        {"date":"2026-01-01","kind":"TRANSFER","amount":10,"fromAccountId":%d,"toAccountId":%d}""".formatted(eur, usd)).andExpect(status().isBadRequest());
        user.post("/api/transactions", """
                        {"date":"2026-01-01","kind":"TRANSFER","amount":10,"fromAccountId":%d,"toAccountId":%d,"counted":true}""".formatted(eur, eur2)).andExpect(status().isBadRequest());
        user.post("/api/transactions", expense(eur, "-5", "2026-01-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.amount").exists());
        user.post("/api/transactions", expense(eur, "1.234", "2026-01-01")).andExpect(status().isBadRequest());

        user.post("/api/transactions", expense(eur, "5", "2026-01-01"))
                .andExpect(jsonPath("$.counted").value(true));
        user.post("/api/transactions", """
                        {"date":"2026-01-01","kind":"EXPENSE","amount":5,"fromAccountId":%d,"counted":false}""".formatted(eur))
                .andExpect(jsonPath("$.counted").value(false));
        user.post("/api/transactions", """
                        {"date":"2026-01-01","kind":"TRANSFER","amount":10,"fromAccountId":%d,"toAccountId":%d}""".formatted(eur, eur2))
                .andExpect(jsonPath("$.counted").value(false))
                .andExpect(jsonPath("$.fromAccountId").value(eur))
                .andExpect(jsonPath("$.toAccountId").value(eur2));
    }

    @Test
    void anotherUsersAccountsTransactionsAndCategoriesAreNotFound() throws Exception {
        long account = account(user, "Mio", "EUR");
        long transaction = transaction(user, expense(account, "10", "2026-01-01"));
        long category = ((Number) read(user.get("/api/categories"), "$[0].id")).longValue();

        Api.User other = new Api(mvc).newUser();
        long otherAccount = account(other, "Suo", "EUR");

        other.get("/api/accounts/" + account).andExpect(status().isNotFound());
        other.put("/api/accounts/" + account, """
                        {"name":"Preso","type":"CASH","currency":"EUR"}""").andExpect(status().isNotFound());
        other.post("/api/accounts/" + account + "/balance", """
                        {"balance":0,"date":"2026-01-01"}""").andExpect(status().isNotFound());
        other.delete("/api/accounts/" + account).andExpect(status().isNotFound());
        other.get("/api/transactions/" + transaction).andExpect(status().isNotFound());
        other.put("/api/transactions/" + transaction, expense(otherAccount, "1", "2026-01-01"))
                .andExpect(status().isNotFound());
        other.delete("/api/transactions/" + transaction).andExpect(status().isNotFound());
        other.post("/api/transactions", expense(account, "1", "2026-01-01")).andExpect(status().isNotFound());
        other.post("/api/transactions", """
                        {"date":"2026-01-01","kind":"EXPENSE","amount":1,"fromAccountId":%d,"categoryId":%d}""".formatted(otherAccount, category)).andExpect(status().isNotFound());
        other.get("/api/transactions?accountId=" + account)
                .andExpect(jsonPath("$.totalItems").value(0));

        expectBalance(account, "-10.00");
    }

    @Test
    void theListIsFilteredAndPaged() throws Exception {
        long bank = account(user, "Banca", "EUR");
        long cash = account(user, "Contanti", "EUR");
        long travel = id(user.post("/api/categories", """
                {"name":"Vacanze","emoji":"🏖️"}""").andExpect(status().isCreated()));
        long trains = id(user.post("/api/categories", """
                {"name":"Treni","parentId":%d}""".formatted(travel)).andExpect(status().isCreated()));

        transaction(user, """
                {"date":"2026-03-01","kind":"EXPENSE","amount":79.80,"fromAccountId":%d,"categoryId":%d,
                 "note":"Frecciarossa Roma","tags":["Roma 2026","lavoro"]}""".formatted(bank, trains));
        transaction(user, """
                {"date":"2026-03-02","kind":"EXPENSE","amount":30,"fromAccountId":%d,"categoryId":%d,
                 "tags":["roma 2026"]}""".formatted(cash, travel));
        transaction(user, expense(bank, "5", "2026-02-15"));
        transaction(user, expense(bank, "6", "2026-04-01"));

        user.get("/api/transactions?size=2")
                .andExpect(jsonPath("$.totalItems").value(4))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[*].date", contains("2026-04-01", "2026-03-02")));
        user.get("/api/transactions?from=2026-03-01&to=2026-03-31")
                .andExpect(jsonPath("$.totalItems").value(2));
        user.get("/api/transactions?accountId=" + cash).andExpect(jsonPath("$.items[*].amount", contains(30.00)));
        // A category also matches its subcategories.
        user.get("/api/transactions?categoryId=" + travel)
                .andExpect(jsonPath("$.totalItems").value(2));
        user.get("/api/transactions?categoryId=" + trains)
                .andExpect(jsonPath("$.totalItems").value(1));
        user.get("/api/transactions?tag=ROMA 2026")
                .andExpect(jsonPath("$.totalItems").value(2));
        user.get("/api/transactions?q=freccia").andExpect(jsonPath("$.items[0].tags", contains("lavoro", "Roma 2026")));
    }

    @Test
    void tagsAreCreatedByNameAndCanBeRenamedOrDeleted() throws Exception {
        long bank = account(user, "Banca", "EUR");
        long transaction = transaction(user, """
                {"date":"2026-01-01","kind":"EXPENSE","amount":1,"fromAccountId":%d,"tags":["Casa","casa","Regalo"]}""".formatted(bank));

        user.get("/api/tags").andExpect(jsonPath("$[*].name", contains("Casa", "Regalo")));
        long casa = ((Number) read(user.get("/api/tags"), "$[0].id")).longValue();
        long regalo = ((Number) read(user.get("/api/tags"), "$[1].id")).longValue();

        user.put("/api/tags/" + casa, """
                        {"name":"regalo"}""").andExpect(status().isConflict());
        user.put("/api/tags/" + casa, """
                        {"name":"Casa nuova"}""").andExpect(status().isOk());
        user.delete("/api/tags/" + regalo).andExpect(status().isNoContent());

        user.get("/api/transactions/" + transaction).andExpect(jsonPath("$.tags", contains("Casa nuova")));
        new Api(mvc).newUser().get("/api/tags").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void accountRules() throws Exception {
        long bank = account(user, "Banca", "EUR");
        long empty = account(user, "Vuoto", "EUR");

        user.post("/api/accounts", """
                        {"name":"BANCA","type":"SAVINGS","currency":"EUR"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_NAME"));
        user.post("/api/accounts", """
                        {"name":"Strano","type":"CASH","currency":"ABC"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").doesNotExist());
        user.post("/api/accounts", """
                        {"name":"Strano","type":"CASH","currency":"eur"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"))
                .andExpect(jsonPath("$.fieldErrors.currency").exists());

        transaction(user, expense(bank, "1", "2026-01-01"));
        user.put("/api/accounts/" + bank, """
                        {"name":"Banca","type":"CHECKING","currency":"USD"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_CURRENCY_LOCKED"));
        user.delete("/api/accounts/" + bank)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_IN_USE"));
        user.put("/api/accounts/" + bank, """
                        {"name":"Banca","type":"CHECKING","currency":"EUR","archived":true}""").andExpect(status().isOk());
        user.delete("/api/accounts/" + empty).andExpect(status().isNoContent());

        List<String> names = read(user.get("/api/accounts"), "$[*].name");
        assertThat(names).containsExactly("Banca");
    }
}
