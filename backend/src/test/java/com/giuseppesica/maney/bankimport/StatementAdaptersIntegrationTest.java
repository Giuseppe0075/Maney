package com.giuseppesica.maney.bankimport;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Statement formats end to end (docs/statement-adapters.md): automatic detection, Trade Republic and Revolut report
 * uploads, own accounts recognised by IBAN, the statement's IBAN saved on the account, against a real Postgres.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class StatementAdaptersIntegrationTest {

    /** The IBAN of the Revolut account in the fixtures (invented). */
    private static final String REVOLUT_IBAN = "IT02A0366901600123456789012";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DataSource dataSource;

    private Api.User user;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
    }

    private static long account(Api.User owner, String name, String iban) throws Exception {
        String ibanField = iban == null ? "" : ",\"iban\":\"" + iban + "\"";
        return id(owner.post("/api/accounts", """
                        {"name":"%s","type":"CHECKING","currency":"EUR"%s}""".formatted(name, ibanField)).andExpect(status().isCreated()));
    }

    private static String fixture(String name) throws IOException {
        try (InputStream in = StatementAdaptersIntegrationTest.class.getResourceAsStream("/statements/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static ResultActions upload(Api.User owner, long accountId, String file) throws Exception {
        return owner.postCsv("/api/bank-imports?accountId=" + accountId, fixture(file));
    }

    private static Object row(ResultActions result, int rowNumber, String field) throws Exception {
        List<Object> values = read(result, "$.rows[?(@.rowNumber == " + rowNumber + ")]." + field);
        return values.getFirst();
    }

    @Test
    void aTradeRepublicExportIsDetectedAndItsTransferToAnOwnIbanSuggested() throws Exception {
        // Spaces and case do not matter.
        long revolut = account(user, "Revolut", "it02 a036 6901 6001 2345 6789 012");
        long broker = account(user, "Broker", null);
        user.get("/api/accounts/" + revolut).andExpect(jsonPath("$.iban").value(REVOLUT_IBAN));

        ResultActions result = upload(user, broker, "trade-republic.csv")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.format").value("TRADE_REPUBLIC"))
                .andExpect(jsonPath("$.preset").value("TRADE_REPUBLIC"))
                .andExpect(jsonPath("$.mappingName").value("TRADE_REPUBLIC"))
                .andExpect(jsonPath("$.rowsRead").value(10))
                .andExpect(jsonPath("$.rowsSkipped").value(2))
                .andExpect(jsonPath("$.errors", hasSize(0)))
                .andExpect(jsonPath("$.warnings[*].row", contains(6, 7)))
                .andExpect(jsonPath("$.warnings[0].message", containsString("record it in Investments")))
                .andExpect(jsonPath("$.reconciliation").doesNotExist())
                .andExpect(jsonPath("$.rows[*].rowNumber", contains(2, 3, 4, 5, 8, 9, 10, 11)));

        // Interest net of tax, a card payment with its merchant type, a refund.
        assertThat(row(result, 3, "amount")).isEqualTo(4.74);
        assertThat(row(result, 3, "kind")).isEqualTo("INCOME");
        assertThat(row(result, 4, "amount")).isEqualTo(-5.70);
        assertThat(row(result, 4, "merchantCategory")).isEqualTo("Grocery stores, supermarkets");
        assertThat(row(result, 4, "externalId")).isEqualTo("0a000000-0000-7000-8000-000000000003");
        assertThat(row(result, 11, "kind")).isEqualTo("INCOME");
        // The direct debit names the real payee, not the user.
        assertThat(row(result, 5, "counterparty")).isEqualTo("ACME HOUSING S.R.L.");
        assertThat(row(result, 5, "kind")).isEqualTo("EXPENSE");
        // Money sent to the IBAN of the user's Revolut account: a transfer to it.
        assertThat(row(result, 9, "kind")).isEqualTo("TRANSFER");
        assertThat(((Number) row(result, 9, "transferAccountId")).longValue()).isEqualTo(revolut);
        // The salary comes from another IBAN.
        assertThat(row(result, 10, "kind")).isEqualTo("INCOME");
        assertThat(row(result, 10, "amount")).isEqualTo(1500.0);

        long importId = id(result);
        user.get("/api/bank-imports").andExpect(jsonPath("$[0].preset").value("TRADE_REPUBLIC"));
        user.get("/api/bank-imports/" + importId).andExpect(jsonPath("$.format").value("TRADE_REPUBLIC"));
    }

    @Test
    void anotherUsersIbanNeverMakesATransfer() throws Exception {
        Api.User other = new Api(mvc).newUser();
        // The same IBAN on another user's account is allowed (unique per user) and never matched.
        account(other, "Revolut", REVOLUT_IBAN);
        long broker = account(user, "Broker", null);
        account(user, "Conto", null);

        ResultActions result = upload(user, broker, "trade-republic.csv").andExpect(status().isCreated());

        assertThat(row(result, 9, "kind")).isEqualTo("EXPENSE");
        List<Object> transferAccount = read(result, "$.rows[?(@.rowNumber == 9)].transferAccountId");
        assertThat(transferAccount).containsOnlyNulls();
    }

    @Test
    void aRevolutReportSavesItsIbanOnAnAccountWithoutOne() throws Exception {
        long revolut = account(user, "Revolut", null);

        ResultActions result = upload(user, revolut, "revolut-report-it.csv")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.format").value("REVOLUT_REPORT"))
                .andExpect(jsonPath("$.rowsRead").value(5))
                .andExpect(jsonPath("$.counts.total").value(5))
                .andExpect(jsonPath("$.errors", hasSize(0)))
                .andExpect(jsonPath("$.warnings[*].row", contains(0, 0)))
                .andExpect(jsonPath(
                        "$.warnings[*].message",
                        contains(
                                containsString("savings and investment sections"),
                                containsString("Saved the statement's IBAN on this account"))))
                .andExpect(jsonPath("$.reconciliation.statementBalance").value(1130.10))
                .andExpect(jsonPath("$.reconciliation.date").value("2026-11-12"));
        user.get("/api/accounts/" + revolut).andExpect(jsonPath("$.iban").value(REVOLUT_IBAN));

        // Repaired text; top-ups are transfers; a payment to a person names them.
        assertThat(row(result, 47, "description")).isEqualTo("Città Libri");
        assertThat(row(result, 47, "kind")).isEqualTo("EXPENSE");
        assertThat(row(result, 48, "kind")).isEqualTo("TRANSFER");
        assertThat(row(result, 49, "kind")).isEqualTo("TRANSFER");
        assertThat(row(result, 49, "counterparty")).isEqualTo("MARIO ROSSI");
        assertThat(row(result, 50, "kind")).isEqualTo("EXPENSE");
        assertThat(row(result, 50, "counterparty")).isEqualTo("LUCA BIANCHI");
        assertThat(row(result, 51, "amount")).isEqualTo(885.0);

        // The English report of the same account: the IBAN is already there, nothing to say.
        upload(user, revolut, "revolut-report-en.csv")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.format").value("REVOLUT_REPORT"))
                .andExpect(jsonPath("$.warnings", hasSize(1)));

        // Another account, with another IBAN: a warning, and the import goes on.
        long other = account(user, "Altro", "IT40S0542811101000000123456");
        upload(user, other, "revolut-report-en.csv")
                .andExpect(status().isCreated())
                .andExpect(jsonPath(
                        "$.warnings[*].message",
                        org.hamcrest.Matchers.hasItem(containsString("This statement is for IBAN " + REVOLUT_IBAN
                                + ", the account has IT40S0542811101000000123456"))));
        // An account without an IBAN while another has the statement's: not saved twice.
        long third = account(user, "Terzo", null);
        upload(user, third, "revolut-report-en.csv")
                .andExpect(status().isCreated())
                .andExpect(jsonPath(
                        "$.warnings[*].message",
                        org.hamcrest.Matchers.hasItem(
                                containsString("which is the IBAN of your account \"Revolut\""))));
        user.get("/api/accounts/" + third).andExpect(jsonPath("$.iban").doesNotExist());
    }

    @Test
    void aReportWithoutTheAccountsCurrencyAndUnknownOrMismatchedFilesAre400() throws Exception {
        long usd = id(user.post("/api/accounts", """
                        {"name":"Dollars","type":"CHECKING","currency":"GBP"}""").andExpect(status().isCreated()));
        upload(user, usd, "revolut-report-it.csv")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STATEMENT_NO_ACCOUNT_SECTION"))
                .andExpect(jsonPath("$.currencies", contains("EUR", "USD")));

        long broker = account(user, "Broker", null);
        user.postCsv("/api/bank-imports?preset=REVOLUT&accountId=" + broker, fixture("trade-republic.csv"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STATEMENT_FORMAT_MISMATCH"))
                .andExpect(jsonPath("$.format").value("REVOLUT"))
                .andExpect(jsonPath("$.detectedFormat").value("TRADE_REPUBLIC"));
        user.postCsv("/api/bank-imports?preset=AUTO&accountId=" + broker, "Data;Importo\n01/12/2026;-1,00\n")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STATEMENT_FORMAT_UNKNOWN"));
        user.postCsv("/api/bank-imports?preset=TRADE_REPUBLIC&accountId=" + broker, fixture("trade-republic.csv"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.format").value("TRADE_REPUBLIC"));
    }

    @Test
    void accountIbansAreNormalizedValidatedAndUniquePerUser() throws Exception {
        long first = account(user, "Primo", " de89 3704 0044 0532 0130 00 ");
        user.get("/api/accounts/" + first).andExpect(jsonPath("$.iban").value("DE89370400440532013000"));

        user.post("/api/accounts", """
                        {"name":"Secondo","type":"CHECKING","currency":"EUR","iban":"DE89370400440532013000"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IBAN_IN_USE"))
                .andExpect(jsonPath("$.accountId").value(first));
        user.post("/api/accounts", """
                        {"name":"Terzo","type":"CHECKING","currency":"EUR","iban":"not an iban"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"))
                .andExpect(jsonPath("$.fieldErrors.iban").exists());

        long second = account(user, "Secondo", null);
        user.put("/api/accounts/" + second, """
                        {"name":"Secondo","type":"CHECKING","currency":"EUR","iban":"DE89 3704 0044 0532 0130 00"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IBAN_IN_USE"));
        // Keeping its own IBAN on update is fine; a blank one clears it.
        user.put("/api/accounts/" + first, """
                        {"name":"Primo","type":"CHECKING","currency":"EUR","iban":"DE89370400440532013000"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.iban").value("DE89370400440532013000"));
        user.put("/api/accounts/" + first, """
                        {"name":"Primo","type":"CHECKING","currency":"EUR","iban":" "}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.iban").doesNotExist());
    }

    @Test
    void aMappingCannotStartFromAuto() throws Exception {
        user.post("/api/bank-mappings", """
                        {"name":"Banca","preset":"AUTO","settings":{
                          "delimiter":";","decimalSeparator":",","dateFormat":"dd/MM/yyyy",
                          "dateColumn":"Data","amountColumn":"Importo"}}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        user.post("/api/bank-mappings", """
                        {"name":"Banca","preset":"TRADE_REPUBLIC","settings":{
                          "delimiter":";","decimalSeparator":",","dateFormat":"dd/MM/yyyy",
                          "dateColumn":"Data","amountColumn":"Importo"}}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.preset").value("TRADE_REPUBLIC"));
    }

    @Test
    void aRuleBeatsTheStatementsTopUpHint() throws Exception {
        long revolut = account(user, "Revolut", null);
        long other = account(user, "Secondo", null);
        String file = "Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance\n"
                + "TOPUP,Current,2026-12-04 08:00:00,2026-12-04 08:00:01,Cashback Bonus,5.00,0.00,EUR,COMPLETED,5.00\n";

        ResultActions first =
                user.postCsv("/api/bank-imports?accountId=" + revolut, file).andExpect(status().isCreated());
        assertThat(row(first, 2, "kind")).isEqualTo("TRANSFER");

        // The user files it as income and remembers it: the next statement's top-up follows the rule.
        long category = id(user.post("/api/categories", """
                        {"name":"Bonus (import)"}""").andExpect(status().isCreated()));
        long rule = id(user.post("/api/category-rules", """
                        {"pattern":"cashback bonus","match":"CONTAINS","categoryId":%d,"kind":"INCOME"}""".formatted(category)).andExpect(status().isCreated()));
        ResultActions next =
                user.postCsv("/api/bank-imports?accountId=" + other, file).andExpect(status().isCreated());
        assertThat(row(next, 2, "kind")).isEqualTo("INCOME");
        assertThat(((Number) row(next, 2, "categoryId")).longValue()).isEqualTo(category);
        assertThat(row(next, 2, "suggestionSource")).isEqualTo("RULE");
        assertThat(((Number) row(next, 2, "suggestedRuleId")).longValue()).isEqualTo(rule);
    }

    @Test
    void anIbanSavedElsewhereAtTheSameTimeIsOnlyAWarning() throws Exception {
        long revolut = account(user, "Revolut", null);
        long other = account(user, "Altro", null);
        // Another transaction gives the statement's IBAN to the other account and has not committed yet: the upload
        // does not see it, then its own save hits the unique index once that transaction commits.
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement update = connection.prepareStatement("update account set iban = ? where id = ?")) {
                update.setString(1, REVOLUT_IBAN);
                update.setLong(2, other);
                update.executeUpdate();
            }
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<ResultActions> upload = executor.submit(() -> upload(user, revolut, "revolut-report-it.csv"));
                awaitBlockedOnALock();
                connection.commit();
                upload.get(30, TimeUnit.SECONDS)
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.counts.total").value(5))
                        .andExpect(jsonPath(
                                "$.warnings[*].message",
                                org.hamcrest.Matchers.hasItem(
                                        containsString("The statement's IBAN " + REVOLUT_IBAN + " was not saved"))));
            } finally {
                executor.shutdownNow();
            }
        }
        user.get("/api/accounts/" + revolut).andExpect(jsonPath("$.iban").doesNotExist());
        user.get("/api/accounts/" + other).andExpect(jsonPath("$.iban").value(REVOLUT_IBAN));
    }

    /** Waits until some statement is waiting for a lock (the upload's IBAN save, behind the open transaction). */
    private void awaitBlockedOnALock() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject("select count(*) from pg_locks where not granted", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("The upload never waited for the IBAN save");
    }
}
