package com.giuseppesica.maney.bankimport;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.test.web.servlet.ResultActions;

/** Bank CSV import end to end: upload, suggestions, duplicates, review, commit, discard, against a real Postgres. */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class BankImportIntegrationTest {

    private static final String REVOLUT_HEADER =
            "Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance\n";

    /** The Revolut statement used by most tests; balances start from 1000.00 on 30/11. */
    private static final String REVOLUT = REVOLUT_HEADER
            + "CARD_PAYMENT,Current,2026-12-01 18:00:00,2026-12-02 10:28:16,Esselunga,-55.65,0.00,EUR,COMPLETED,944.35\n"
            + "CARD_PAYMENT,Current,2026-12-03 12:00:00,2026-12-03 12:00:05,Amazon.it*AB12CD,-10.00,0.50,EUR,COMPLETED,933.85\n"
            + "TRANSFER,Current,2026-12-04 09:00:00,2026-12-04 09:00:01,To Trade Republic,-100.00,0.00,EUR,COMPLETED,833.85\n"
            + "CARD_PAYMENT,Current,2026-12-06 08:00:00,2026-12-06 08:30:00,Bar Centrale,-2.50,0.00,EUR,COMPLETED,831.35\n"
            + "CARD_PAYMENT,Current,2026-12-07 20:00:00,2026-12-07 21:00:00,Ristorante Da Mario,-30.00,0.00,EUR,COMPLETED,801.35\n"
            + "CARD_PAYMENT,Current,2026-12-08 08:00:00,,Edicola,-1.50,0.00,EUR,PENDING,\n";

    @Autowired
    private MockMvc mvc;

    private Api.User user;
    private long revolut;
    private long broker;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        revolut = account(user, "Revolut", "EUR");
        broker = account(user, "Trade Republic", "EUR");
    }

    private long account(Api.User owner, String name, String currency) throws Exception {
        return id(owner.post("/api/accounts", """
                        {"name":"%s","type":"CHECKING","currency":"%s"}""".formatted(name, currency)).andExpect(status().isCreated()));
    }

    /** A new top-level category; the suffix keeps it apart from the categories every user starts with. */
    private long category(Api.User owner, String name) throws Exception {
        return id(owner.post("/api/categories", """
                {"name":"%s (import)"}""".formatted(name)).andExpect(status().isCreated()));
    }

    private ResultActions upload(Api.User owner, long accountId, String csv) throws Exception {
        return owner.postCsv("/api/bank-imports?preset=REVOLUT&fileName=revolut.csv&accountId=" + accountId, csv);
    }

    private long uploaded(Api.User owner, long accountId, String csv) throws Exception {
        return id(upload(owner, accountId, csv).andExpect(status().isCreated()));
    }

    private static long rowId(ResultActions result, int rowNumber) throws Exception {
        List<Number> ids = read(result, "$.rows[?(@.rowNumber == " + rowNumber + ")].id");
        return ids.getFirst().longValue();
    }

    private static String accept(long rowId, String kind) {
        return """
                {"rowId":%d,"status":"ACCEPTED","kind":"%s"}""".formatted(rowId, kind);
    }

    private static String rows(String... reviews) {
        return "{\"rows\":[" + String.join(",", reviews) + "]}";
    }

    private void expectBalance(long accountId, double balance) throws Exception {
        user.get("/api/accounts/" + accountId).andExpect(jsonPath("$.balance").value(balance));
    }

    @Test
    void uploadSuggestsReviewsAndCommitsIntoTheLedger() throws Exception {
        long groceries = category(user, "Spesa");
        long shopping = category(user, "Shopping");
        long restaurants = category(user, "Ristoranti");
        long rule =
                id(user.post("/api/category-rules", """
                        {"pattern":"esselunga","match":"CONTAINS","categoryId":%d}""".formatted(groceries)).andExpect(status().isCreated()));
        // History: an older Amazon purchase entered by hand.
        user.post("/api/transactions", """
                        {"date":"2026-10-01","kind":"EXPENSE","amount":20,"fromAccountId":%d,"categoryId":%d,"note":"Amazon"}""".formatted(revolut, shopping)).andExpect(status().isCreated());
        user.post("/api/accounts/" + revolut + "/balance", """
                        {"balance":1000.00,"date":"2026-11-30"}""").andExpect(status().isOk());
        // The coffee of 6/12 was already typed in, a day early.
        long coffee = id(user.post("/api/transactions", """
                        {"date":"2026-12-05","kind":"EXPENSE","amount":2.50,"fromAccountId":%d,"note":"caffè"}""".formatted(revolut)).andExpect(status().isCreated()));

        ResultActions uploaded = upload(user, revolut, REVOLUT)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REVIEW"))
                .andExpect(jsonPath("$.accountId").value(revolut))
                .andExpect(jsonPath("$.fileName").value("revolut.csv"))
                .andExpect(jsonPath("$.preset").value("REVOLUT"))
                .andExpect(jsonPath("$.format").value("REVOLUT"))
                .andExpect(jsonPath("$.rowsRead").value(6))
                .andExpect(jsonPath("$.rowsSkipped").value(1))
                .andExpect(jsonPath("$.errors", hasSize(0)))
                .andExpect(jsonPath("$.counts.total").value(5))
                .andExpect(jsonPath("$.counts.pending").value(5))
                .andExpect(jsonPath("$.reconciliation.statementBalance").value(801.35))
                .andExpect(jsonPath("$.reconciliation.date").value("2026-12-07"))
                .andExpect(jsonPath("$.reconciliation.maneyBalance").doesNotExist())
                .andExpect(jsonPath("$.rows[*].rowNumber", contains(2, 3, 4, 5, 6)))
                // From a rule.
                .andExpect(jsonPath("$.rows[0].date").value("2026-12-01")) // the started date, not the completed one
                .andExpect(jsonPath("$.rows[0].amount").value(-55.65))
                .andExpect(jsonPath("$.rows[0].kind").value("EXPENSE"))
                .andExpect(jsonPath("$.rows[0].categoryId").value(groceries))
                .andExpect(jsonPath("$.rows[0].suggestionSource").value("RULE"))
                .andExpect(jsonPath("$.rows[0].suggestedRuleId").value(rule))
                // From history; amount − fee.
                .andExpect(jsonPath("$.rows[1].amount").value(-10.50))
                .andExpect(jsonPath("$.rows[1].categoryId").value(shopping))
                .andExpect(jsonPath("$.rows[1].suggestionSource").value("HISTORY"))
                .andExpect(jsonPath("$.rows[1].merchant").value("amazon it"))
                // Names another account: a transfer.
                .andExpect(jsonPath("$.rows[2].kind").value("TRANSFER"))
                .andExpect(jsonPath("$.rows[2].transferAccountId").value(broker))
                // Typed in by hand already.
                .andExpect(jsonPath("$.rows[3].status").value("PENDING"))
                .andExpect(jsonPath("$.rows[3].duplicateOf").value(coffee))
                .andExpect(jsonPath("$.rows[3].possibleDuplicate").value(true))
                .andExpect(jsonPath("$.rows[4].suggestionSource").value("NONE"))
                .andExpect(jsonPath("$.rows[4].categoryId").doesNotExist())
                .andExpect(jsonPath("$.rows[4].possibleDuplicate").value(false));
        long importId = id(uploaded);

        // Nothing is in the ledger yet, and pending rows block the commit.
        expectBalance(revolut, 1000.00 - 2.50);
        user.post("/api/bank-imports/" + importId + "/commit", "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("5 rows are still to review: rows 2, 3, 4, 5, 6"))
                .andExpect(jsonPath("$.code").value("IMPORT_PENDING_ROWS"))
                .andExpect(jsonPath("$.rowNumbers", contains(2, 3, 4, 5, 6)));

        user.patch(
                        "/api/bank-imports/" + importId + "/rows",
                        rows(
                                accept(rowId(uploaded, 2), "EXPENSE")
                                        .replace("}", ",\"categoryId\":" + groceries + "}"),
                                accept(rowId(uploaded, 3), "EXPENSE").replace("}", ",\"categoryId\":" + shopping + "}"),
                                accept(rowId(uploaded, 4), "TRANSFER")
                                        .replace("}", ",\"transferAccountId\":" + broker + "}"),
                                """
                        {"rowId":%d,"status":"SKIPPED","kind":"EXPENSE"}""".formatted(rowId(uploaded, 5)),
                                """
                        {"rowId":%d,"status":"ACCEPTED","kind":"EXPENSE","categoryId":%d,"note":"Cena",
                         "tags":["Roma"," roma ","Lavoro"],"remember":true}""".formatted(rowId(uploaded, 6), restaurants)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.pending").value(0))
                .andExpect(jsonPath("$.counts.accepted").value(4))
                .andExpect(jsonPath("$.counts.skipped").value(1))
                .andExpect(jsonPath("$.rows[4].note").value("Cena"))
                .andExpect(jsonPath("$.rows[4].tags", contains("Roma", "Lavoro")));
        // "Remember" learned the merchant.
        user.get("/api/category-rules")
                .andExpect(jsonPath("$[?(@.pattern == 'ristorante da mario')].categoryId", contains((int) restaurants)))
                .andExpect(jsonPath("$[?(@.pattern == 'ristorante da mario')].kind", contains("EXPENSE")));

        user.post("/api/bank-imports/" + importId + "/commit", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMMITTED"))
                .andExpect(jsonPath("$.committedAt").exists())
                .andExpect(jsonPath("$.rows[0].transactionId").exists())
                .andExpect(jsonPath("$.rows[3].transactionId").doesNotExist())
                // The statement and Maney agree once the rows are in.
                .andExpect(jsonPath("$.reconciliation.maneyBalance").value(801.35))
                .andExpect(jsonPath("$.reconciliation.difference").value(0.0));

        expectBalance(revolut, 801.35);
        expectBalance(broker, 100.00);
        user.get("/api/transactions?kind=TRANSFER")
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].fromAccountId").value(revolut))
                .andExpect(jsonPath("$.items[0].toAccountId").value(broker))
                .andExpect(jsonPath("$.items[0].amount").value(100.00))
                .andExpect(jsonPath("$.items[0].counted").value(false))
                .andExpect(jsonPath("$.items[0].imported").value(true))
                .andExpect(jsonPath("$.items[0].note").value("To Trade Republic"));
        user.get("/api/transactions?q=amazon.it")
                .andExpect(jsonPath("$.items[0].amount").value(10.50))
                .andExpect(jsonPath("$.items[0].categoryId").value(shopping))
                .andExpect(jsonPath("$.items[0].counted").value(true))
                .andExpect(jsonPath("$.items[0].date").value("2026-12-03"));
        user.get("/api/transactions?q=cena")
                .andExpect(jsonPath("$.items[0].categoryId").value(restaurants))
                .andExpect(jsonPath("$.items[0].tags", contains("Lavoro", "Roma")));
        // The rule's suggestion was kept: a hit.
        user.get("/api/category-rules").andExpect(jsonPath("$[?(@.id == " + rule + ")].hits", contains(1)));

        // Committed imports are read-only.
        user.patch("/api/bank-imports/" + importId + "/rows", rows(accept(rowId(uploaded, 5), "EXPENSE")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_NOT_OPEN"))
                .andExpect(jsonPath("$.importStatus").value("COMMITTED"));
        user.post("/api/bank-imports/" + importId + "/commit", "").andExpect(status().isConflict());
        user.delete("/api/bank-imports/" + importId).andExpect(status().isConflict());
        user.get("/api/bank-imports")
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].status").value("COMMITTED"))
                .andExpect(jsonPath("$[0].counts.accepted").value(4))
                .andExpect(jsonPath("$[0].counts.skipped").value(1));
    }

    @Test
    void reimportingTheSameFileAddsNothing() throws Exception {
        ResultActions first = upload(user, revolut, REVOLUT).andExpect(status().isCreated());
        long firstId = id(first);
        user.patch(
                        "/api/bank-imports/" + firstId + "/rows",
                        rows(
                                accept(rowId(first, 2), "EXPENSE"),
                                accept(rowId(first, 3), "EXPENSE"),
                                accept(rowId(first, 4), "TRANSFER")
                                        .replace("}", ",\"transferAccountId\":" + broker + "}"),
                                accept(rowId(first, 5), "EXPENSE"),
                                accept(rowId(first, 6), "EXPENSE")))
                .andExpect(status().isOk());
        user.post("/api/bank-imports/" + firstId + "/commit", "").andExpect(status().isOk());
        user.get("/api/transactions?accountId=" + revolut)
                .andExpect(jsonPath("$.totalItems").value(5));

        ResultActions again = upload(user, revolut, REVOLUT)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.counts.duplicates").value(5))
                .andExpect(jsonPath("$.rows[0].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.rows[0].duplicateOf").exists())
                .andExpect(jsonPath("$.rows[0].possibleDuplicate").value(false));
        long againId = id(again);

        // Forcing a duplicate in is refused: it is already in the ledger.
        user.patch("/api/bank-imports/" + againId + "/rows", rows(accept(rowId(again, 2), "EXPENSE")))
                .andExpect(status().isOk());
        user.post("/api/bank-imports/" + againId + "/commit", "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("row 2")))
                .andExpect(jsonPath("$.code").value("IMPORT_ROWS_ALREADY_IMPORTED"))
                .andExpect(jsonPath("$.rowNumbers", contains(2)));
        user.patch("/api/bank-imports/" + againId + "/rows", rows("""
                        {"rowId":%d,"status":"DUPLICATE","kind":"EXPENSE"}""".formatted(rowId(again, 2))))
                .andExpect(status().isOk());
        user.post("/api/bank-imports/" + againId + "/commit", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.accepted").value(0));

        user.get("/api/transactions?accountId=" + revolut)
                .andExpect(jsonPath("$.totalItems").value(5));
        expectBalance(revolut, -198.65);

        // Two identical rows on the same day are two movements, and only the new one is new.
        String twoCoffees = REVOLUT
                + "CARD_PAYMENT,Current,2026-12-06 09:00:00,2026-12-06 09:30:00,Bar Centrale,-2.50,0.00,EUR,COMPLETED,798.85\n";
        upload(user, revolut, twoCoffees)
                .andExpect(jsonPath("$.counts.duplicates").value(5))
                .andExpect(jsonPath("$.counts.pending").value(1))
                .andExpect(jsonPath("$.rows[5].status").value("PENDING"));
    }

    @Test
    void deletingAllDataRemovesImportsMappingsAndRules() throws Exception {
        long groceries = category(user, "Spesa");
        user.post("/api/category-rules", """
                        {"pattern":"esselunga","match":"CONTAINS","categoryId":%d}""".formatted(groceries)).andExpect(status().isCreated());
        user.post("/api/bank-mappings", """
                        {"name":"Broker","accountId":%d,"preset":"GENERIC","settings":{
                          "delimiter":";","decimalSeparator":",","dateFormat":"dd.MM.yyyy","headerRow":1,
                          "dateColumn":"Datum","amountColumn":"Betrag","descriptionColumn":"Beschreibung"}}""".formatted(broker)).andExpect(status().isCreated());
        ResultActions committed = upload(user, revolut, REVOLUT).andExpect(status().isCreated());
        long committedId = id(committed);
        user.patch(
                        "/api/bank-imports/" + committedId + "/rows",
                        rows(
                                accept(rowId(committed, 2), "EXPENSE"),
                                accept(rowId(committed, 3), "EXPENSE"),
                                accept(rowId(committed, 4), "TRANSFER")
                                        .replace("}", ",\"transferAccountId\":" + broker + "}"),
                                accept(rowId(committed, 5), "EXPENSE"),
                                accept(rowId(committed, 6), "EXPENSE")))
                .andExpect(status().isOk());
        user.post("/api/bank-imports/" + committedId + "/commit", "").andExpect(status().isOk());
        uploaded(user, broker, REVOLUT);

        Api.User other = new Api(mvc).newUser();
        long othersAccount = account(other, "Mio", "EUR");
        uploaded(other, othersAccount, REVOLUT);

        user.post("/api/user/me/delete-data", """
                        {"confirm":"DELETE"}""").andExpect(status().isNoContent());

        user.get("/api/bank-imports").andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/bank-mappings").andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/category-rules").andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/accounts").andExpect(jsonPath("$", hasSize(0)));
        other.get("/api/bank-imports").andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void theOtherSideOfAnImportedTransferIsADuplicate() throws Exception {
        long importId = uploaded(
                user,
                revolut,
                REVOLUT_HEADER
                        + "TRANSFER,Current,2026-12-04 09:00:00,2026-12-04 09:00:01,To Trade Republic,-100.00,0.00,EUR,COMPLETED,\n");
        ResultActions revolutImport = user.get("/api/bank-imports/" + importId);
        user.patch(
                        "/api/bank-imports/" + importId + "/rows",
                        rows(accept(rowId(revolutImport, 2), "TRANSFER")
                                .replace("}", ",\"transferAccountId\":" + broker + "}")))
                .andExpect(status().isOk());
        long transfer = ((Number) read(
                        user.post("/api/bank-imports/" + importId + "/commit", "")
                                .andExpect(status().isOk()),
                        "$.rows[0].transactionId"))
                .longValue();

        // The broker's export, read with a saved mapping: the same 100 arriving two days later.
        long mapping = id(user.post("/api/bank-mappings", """
                        {"name":"Trade Republic","accountId":%d,"preset":"GENERIC","settings":{
                          "delimiter":";","decimalSeparator":",","dateFormat":"dd.MM.yyyy","headerRow":1,
                          "dateColumn":"Datum","amountColumn":"Betrag","descriptionColumn":"Beschreibung"}}""".formatted(broker)).andExpect(status().isCreated()));
        user.postCsv(
                        "/api/bank-imports?accountId=" + broker + "&mappingId=" + mapping,
                        "Datum;Beschreibung;Betrag\n06.12.2026;Einzahlung Revolut;100,00\n06.12.2026;Zinsen;1,23\n")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mappingName").value("Trade Republic"))
                .andExpect(jsonPath("$.preset").value("GENERIC"))
                .andExpect(jsonPath("$.format").value("GENERIC"))
                .andExpect(jsonPath("$.rows[0].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.rows[0].duplicateOf").value(transfer))
                .andExpect(jsonPath("$.rows[0].kind").value("TRANSFER"))
                .andExpect(jsonPath("$.rows[0].transferAccountId").value(revolut))
                .andExpect(jsonPath("$.rows[1].status").value("PENDING"))
                .andExpect(jsonPath("$.rows[1].kind").value("INCOME"))
                .andExpect(jsonPath("$.reconciliation").doesNotExist());
    }

    @Test
    void bothSidesOfATransferInReviewAreBookedOnce() throws Exception {
        long mapping = id(user.post("/api/bank-mappings", """
                        {"name":"Trade Republic","accountId":%d,"preset":"GENERIC","settings":{
                          "delimiter":";","decimalSeparator":",","dateFormat":"dd.MM.yyyy","headerRow":1,
                          "dateColumn":"Datum","amountColumn":"Betrag","descriptionColumn":"Beschreibung"}}""".formatted(broker)).andExpect(status().isCreated()));
        // Both statements uploaded before either is committed.
        ResultActions a = upload(
                        user,
                        revolut,
                        REVOLUT_HEADER
                                + "TRANSFER,Current,2026-12-04 09:00:00,2026-12-04 09:00:01,To Trade Republic,-100.00,0.00,EUR,COMPLETED,\n")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rows[0].transferAccountId").value(broker));
        long importA = id(a);
        long rowA = rowId(a, 2);
        ResultActions b = user.postCsv(
                        "/api/bank-imports?accountId=" + broker + "&mappingId=" + mapping,
                        "Datum;Beschreibung;Betrag\n06.12.2026;Einzahlung Revolut;100,00\n")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rows[0].status").value("PENDING"))
                .andExpect(jsonPath("$.rows[0].transferAccountId").value(revolut))
                // The other import's transfer row is pointed out on both sides.
                .andExpect(jsonPath("$.rows[0].possibleDuplicate").value(true))
                .andExpect(jsonPath("$.rows[0].otherSideImportId").value(importA))
                .andExpect(jsonPath("$.rows[0].otherSideRowId").value(rowA));
        long importB = id(b);
        long rowB = rowId(b, 2);
        user.get("/api/bank-imports/" + importA)
                .andExpect(jsonPath("$.rows[0].otherSideImportId").value(importB))
                .andExpect(jsonPath("$.rows[0].possibleDuplicate").value(true));

        // The user accepts both anyway.
        user.patch(
                        "/api/bank-imports/" + importA + "/rows",
                        rows(accept(rowA, "TRANSFER").replace("}", ",\"transferAccountId\":" + broker + "}")))
                .andExpect(status().isOk());
        user.patch(
                        "/api/bank-imports/" + importB + "/rows",
                        rows(accept(rowB, "TRANSFER").replace("}", ",\"transferAccountId\":" + revolut + "}")))
                .andExpect(status().isOk());
        long transfer = ((Number) read(
                        user.post("/api/bank-imports/" + importA + "/commit", "")
                                .andExpect(status().isOk()),
                        "$.rows[0].transactionId"))
                .longValue();

        // B's commit stops with a 409 and keeps its row as a duplicate of A's transfer, so nothing is silent.
        user.post("/api/bank-imports/" + importB + "/commit", "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("row 2")))
                .andExpect(jsonPath("$.code").value("TRANSFER_ALREADY_BOOKED"))
                .andExpect(jsonPath("$.rowNumbers", contains(2)));
        user.get("/api/bank-imports/" + importB)
                .andExpect(jsonPath("$.status").value("REVIEW"))
                .andExpect(jsonPath("$.rows[0].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.rows[0].duplicateOf").value(transfer))
                .andExpect(jsonPath("$.rows[0].transactionId").doesNotExist());
        user.post("/api/bank-imports/" + importB + "/commit", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMMITTED"));

        user.get("/api/transactions?accountId=" + broker)
                .andExpect(jsonPath("$.totalItems").value(1));
        user.get("/api/transactions?accountId=" + revolut)
                .andExpect(jsonPath("$.totalItems").value(1));
        expectBalance(broker, 100.0);
        expectBalance(revolut, -100.0);
    }

    @Test
    void anOtherSideCommittedDuringTheReviewIsPointedOut() throws Exception {
        long intesa = account(user, "Intesa", "EUR");
        long mapping = id(user.post("/api/bank-mappings", """
                        {"name":"Trade Republic","accountId":%d,"preset":"GENERIC","settings":{
                          "delimiter":";","decimalSeparator":",","dateFormat":"dd.MM.yyyy","headerRow":1,
                          "dateColumn":"Datum","amountColumn":"Betrag","descriptionColumn":"Beschreibung"}}""".formatted(broker)).andExpect(status().isCreated()));
        // Both statements uploaded before either is committed.
        ResultActions a = upload(
                        user,
                        revolut,
                        REVOLUT_HEADER
                                + "TRANSFER,Current,2026-12-04 09:00:00,2026-12-04 09:00:01,To Trade Republic,-100.00,0.00,EUR,COMPLETED,\n")
                .andExpect(status().isCreated());
        long importA = id(a);
        ResultActions b = user.postCsv(
                        "/api/bank-imports?accountId=" + broker + "&mappingId=" + mapping,
                        "Datum;Beschreibung;Betrag\n06.12.2026;Einzahlung Revolut;100,00\n06.12.2026;Zinsen;1,23\n"
                                + "20.12.2026;Einzahlung Revolut;100,00\n")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rows[0].otherSideImportId").value(importA))
                .andExpect(jsonPath("$.rows[0].duplicateOf").doesNotExist());
        long importB = id(b);
        long rowB = rowId(b, 2);

        user.patch(
                        "/api/bank-imports/" + importA + "/rows",
                        rows(accept(rowId(a, 2), "TRANSFER").replace("}", ",\"transferAccountId\":" + broker + "}")))
                .andExpect(status().isOk());
        long transfer = ((Number) read(
                        user.post("/api/bank-imports/" + importA + "/commit", "")
                                .andExpect(status().isOk()),
                        "$.rows[0].transactionId"))
                .longValue();

        // A is in the ledger now: B's row points at A's transfer instead of A's row, still pending.
        user.get("/api/bank-imports/" + importB)
                .andExpect(jsonPath("$.status").value("REVIEW"))
                .andExpect(jsonPath("$.rows[0].status").value("PENDING"))
                .andExpect(jsonPath("$.rows[0].duplicateOf").value(transfer))
                .andExpect(jsonPath("$.rows[0].possibleDuplicate").value(true))
                .andExpect(jsonPath("$.rows[0].otherSideImportId").doesNotExist())
                .andExpect(jsonPath("$.rows[0].otherSideRowId").doesNotExist())
                // Interest, and a transfer two weeks later, are not it.
                .andExpect(jsonPath("$.rows[1].possibleDuplicate").value(false))
                .andExpect(jsonPath("$.rows[2].possibleDuplicate").value(false))
                .andExpect(jsonPath("$.rows[2].duplicateOf").doesNotExist());
        // A transfer from another account is not A's; set back to Revolut, it is again.
        user.patch("/api/bank-imports/" + importB + "/rows", rows("""
                        {"rowId":%d,"status":"PENDING","kind":"TRANSFER","transferAccountId":%d}""".formatted(rowB, intesa)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].duplicateOf").doesNotExist())
                .andExpect(jsonPath("$.rows[0].possibleDuplicate").value(false));
        user.patch("/api/bank-imports/" + importB + "/rows", rows("""
                        {"rowId":%d,"status":"PENDING","kind":"TRANSFER","transferAccountId":%d}""".formatted(rowB, revolut)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].duplicateOf").value(transfer))
                .andExpect(jsonPath("$.rows[0].possibleDuplicate").value(true));

        // The read did not change the row, and skipping it lets B in without a second transfer.
        user.patch(
                        "/api/bank-imports/" + importB + "/rows",
                        rows(
                                """
                        {"rowId":%d,"status":"SKIPPED","kind":"TRANSFER"}""".formatted(rowB),
                                accept(rowId(b, 3), "INCOME"),
                                accept(rowId(b, 4), "TRANSFER")
                                        .replace("}", ",\"transferAccountId\":" + revolut + "}")))
                .andExpect(status().isOk());
        user.post("/api/bank-imports/" + importB + "/commit", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].status").value("SKIPPED"))
                .andExpect(jsonPath("$.rows[0].duplicateOf").doesNotExist())
                .andExpect(jsonPath("$.rows[0].possibleDuplicate").value(false));

        user.get("/api/transactions?kind=TRANSFER")
                .andExpect(jsonPath("$.totalItems").value(2));
        expectBalance(broker, 201.23);
        expectBalance(revolut, -200.0);
    }

    @Test
    void aSlowRegularExpressionIsSkippedWithAWarning() throws Exception {
        long shopping = category(user, "Shopping");
        user.post("/api/category-rules", """
                        {"pattern":"(.*a){20}x","match":"REGEX","categoryId":%d}""".formatted(shopping)).andExpect(status().isCreated());
        String slow = "a".repeat(400);
        upload(
                        user,
                        revolut,
                        REVOLUT_HEADER
                                + "CARD_PAYMENT,Current,2026-12-01 09:00:00,2026-12-01 09:00:00," + slow
                                + ",-1.00,0.00,EUR,COMPLETED,\n"
                                + "CARD_PAYMENT,Current,2026-12-02 09:00:00,2026-12-02 09:00:00," + slow
                                + ",-2.00,0.00,EUR,COMPLETED,\n")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.counts.total").value(2))
                .andExpect(jsonPath("$.errors", hasSize(0)))
                .andExpect(jsonPath("$.warnings", hasSize(1)))
                .andExpect(jsonPath("$.warnings[0].row").value(2))
                .andExpect(jsonPath("$.warnings[0].message", containsString("(.*a){20}x")));
        user.get("/api/bank-imports").andExpect(jsonPath("$[0].errorCount").value(0));

        // Back-references are refused when the rule is saved.
        user.post("/api/category-rules", """
                        {"pattern":"(a+)+\\\\1b","match":"REGEX","categoryId":%d}""".formatted(shopping))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("Back-references")))
                .andExpect(jsonPath("$.code").value("RULE_BACKREFERENCE"));
    }

    @Test
    void rememberingAVeryLongDescriptionCutsTheRuleAtAWord() throws Exception {
        long bars = category(user, "Bar");
        String description = "Bar Centrale ".repeat(30).trim();
        ResultActions uploaded = upload(
                        user,
                        revolut,
                        REVOLUT_HEADER
                                + "CARD_PAYMENT,Current,2026-12-01 08:00:00,2026-12-01 08:00:00," + description
                                + ",-1.20,0.00,EUR,COMPLETED,\n")
                .andExpect(status().isCreated());
        user.patch("/api/bank-imports/" + id(uploaded) + "/rows", rows("""
                        {"rowId":%d,"status":"ACCEPTED","kind":"EXPENSE","categoryId":%d,"remember":true}""".formatted(rowId(uploaded, 2), bars)))
                .andExpect(status().isOk());
        List<String> patterns = read(user.get("/api/category-rules"), "$[*].pattern");
        assertThat(patterns).singleElement().satisfies(p -> {
            assertThat(p.length()).isLessThanOrEqualTo(255);
            // Cut where a word ends, never inside one.
            String full = description.toLowerCase(java.util.Locale.ROOT);
            assertThat(full).startsWith(p);
            assertThat(full.charAt(p.length())).isEqualTo(' ');
        });
    }

    @Test
    void rulesAreTriedByPriority() throws Exception {
        long groceries = category(user, "Spesa");
        long shopping = category(user, "Shopping");
        user.post("/api/category-rules", """
                        {"pattern":"amazon","match":"CONTAINS","categoryId":%d}""".formatted(groceries)).andExpect(status().isCreated());
        long preferred =
                id(user.post("/api/category-rules", """
                        {"pattern":"^amazon\\\\.it","match":"REGEX","categoryId":%d,"kind":"EXPENSE","priority":5}""".formatted(shopping)).andExpect(status().isCreated()));
        user.get("/api/category-rules").andExpect(jsonPath("$[0].id").value(preferred));

        upload(user, revolut, REVOLUT)
                .andExpect(jsonPath("$.rows[1].categoryId").value(shopping))
                .andExpect(jsonPath("$.rows[1].suggestedRuleId").value(preferred));

        // The same pattern twice is a conflict; a bad regular expression or a transfer kind is refused.
        user.post("/api/category-rules", """
                        {"pattern":"AMAZON","match":"CONTAINS","categoryId":%d}""".formatted(shopping))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RULE_DUPLICATE"));
        user.post("/api/category-rules", """
                        {"pattern":"([","match":"REGEX","categoryId":%d}""".formatted(shopping))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RULE_INVALID_REGEX"));
        user.post("/api/category-rules", """
                        {"pattern":"x","match":"CONTAINS","categoryId":%d,"kind":"TRANSFER"}""".formatted(shopping))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RULE_INVALID_KIND"));
        user.put("/api/category-rules/" + preferred, """
                        {"pattern":"amazon.it","match":"CONTAINS","categoryId":%d,"priority":-1}""".formatted(groceries))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priority").value(-1))
                .andExpect(jsonPath("$.kind").doesNotExist());
        user.delete("/api/category-rules/" + preferred).andExpect(status().isNoContent());
        user.get("/api/category-rules").andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void rememberFillsInTheOtherPendingRowsOfTheMerchant() throws Exception {
        long bars = category(user, "Bar");
        String csv = REVOLUT_HEADER
                + "CARD_PAYMENT,Current,2026-12-01 08:00:00,2026-12-01 08:00:00,Bar Centrale,-1.20,0.00,EUR,COMPLETED,\n"
                + "CARD_PAYMENT,Current,2026-12-02 08:00:00,2026-12-02 08:00:00,BAR CENTRALE *4521,-1.30,0.00,EUR,COMPLETED,\n"
                + "TRANSFER,Current,2026-12-02 09:00:00,2026-12-02 09:00:00,Bar Centrale,5.00,0.00,EUR,COMPLETED,\n";
        ResultActions uploaded = upload(user, revolut, csv).andExpect(status().isCreated());
        user.patch("/api/bank-imports/" + id(uploaded) + "/rows", rows("""
                        {"rowId":%d,"status":"ACCEPTED","kind":"EXPENSE","categoryId":%d,"remember":true}""".formatted(rowId(uploaded, 2), bars)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[1].categoryId").value(bars))
                .andExpect(jsonPath("$.rows[1].suggestionSource").value("RULE"))
                .andExpect(jsonPath("$.rows[1].status").value("PENDING"))
                // A refund from the bar is an income: the expense rule does not apply.
                .andExpect(jsonPath("$.rows[2].categoryId").doesNotExist());

        // Remembering needs a category.
        user.patch("/api/bank-imports/" + id(uploaded) + "/rows", rows("""
                        {"rowId":%d,"status":"PENDING","kind":"EXPENSE","remember":true}""".formatted(rowId(uploaded, 3))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ROW_REMEMBER_NEEDS_CATEGORY"))
                .andExpect(jsonPath("$.rowNumber").value(3));
        // At most 200 remembered rows per batch.
        String one = """
                {"rowId":%d,"status":"ACCEPTED","kind":"EXPENSE","categoryId":%d,"remember":true}""".formatted(rowId(uploaded, 2), bars);
        String many = String.join(",", java.util.Collections.nCopies(201, one));
        user.patch("/api/bank-imports/" + id(uploaded) + "/rows", "{\"rows\":[" + many + "]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("200")))
                .andExpect(jsonPath("$.code").value("REMEMBER_LIMIT"))
                .andExpect(jsonPath("$.maxRemembered").value(200));
    }

    @Test
    void reviewChecksEachRow() throws Exception {
        ResultActions uploaded = upload(user, revolut, REVOLUT).andExpect(status().isCreated());
        long importId = id(uploaded);
        String path = "/api/bank-imports/" + importId + "/rows";
        // Money out cannot be an income; a transfer needs the other account; an adjustment is not a bank row.
        user.patch(path, rows(accept(rowId(uploaded, 2), "INCOME")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("Row 2")))
                .andExpect(jsonPath("$.code").value("ROW_KIND_SIGN"))
                .andExpect(jsonPath("$.rowNumber").value(2));
        user.patch(path, rows(accept(rowId(uploaded, 4), "TRANSFER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("Row 4")))
                .andExpect(jsonPath("$.code").value("ROW_INVALID"))
                .andExpect(jsonPath("$.rowNumber").value(4));
        user.patch(
                        path,
                        rows(accept(rowId(uploaded, 4), "TRANSFER")
                                .replace("}", ",\"transferAccountId\":" + revolut + "}")))
                .andExpect(status().isBadRequest());
        user.patch(path, rows(accept(rowId(uploaded, 2), "ADJUSTMENT")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ROW_KIND_NOT_ALLOWED"))
                .andExpect(jsonPath("$.rowNumber").value(2));
        user.patch(path, rows(accept(rowId(uploaded, 2), "EXPENSE").replace("}", ",\"categoryId\":999999999}")))
                .andExpect(status().isNotFound());
        user.patch(path, rows(accept(999_999_999L, "EXPENSE"))).andExpect(status().isNotFound());
        user.patch(path, "{\"rows\":[]}").andExpect(status().isBadRequest());
        user.patch(path, "{\"rows\":[{\"rowId\":1}]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors").exists());
        // A rejected batch changes nothing.
        user.patch(path, rows(accept(rowId(uploaded, 2), "EXPENSE"), accept(rowId(uploaded, 3), "INCOME")))
                .andExpect(status().isBadRequest());
        user.get("/api/bank-imports/" + importId)
                .andExpect(jsonPath("$.counts.pending").value(5));
    }

    @Test
    void discardThrowsTheImportAway() throws Exception {
        long importId = uploaded(user, revolut, REVOLUT);
        user.delete("/api/bank-imports/" + importId).andExpect(status().isNoContent());
        user.get("/api/bank-imports/" + importId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISCARDED"))
                .andExpect(jsonPath("$.rows", hasSize(0)));
        user.post("/api/bank-imports/" + importId + "/commit", "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_NOT_OPEN"))
                .andExpect(jsonPath("$.importStatus").value("DISCARDED"));
        user.delete("/api/bank-imports/" + importId).andExpect(status().isConflict());
        // A discarded import is not a reason to call the rows duplicates.
        upload(user, revolut, REVOLUT).andExpect(jsonPath("$.counts.pending").value(5));
        user.get("/api/transactions?accountId=" + revolut)
                .andExpect(jsonPath("$.totalItems").value(0));
        user.get("/api/bank-imports")
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[1].status").value("DISCARDED"));
    }

    @Test
    void uploadLimitsAndFileProblems() throws Exception {
        String base = "/api/bank-imports?preset=REVOLUT&accountId=" + revolut;
        user.postCsv(base, "x".repeat(5 * 1024 * 1024 + 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("5 MB")))
                .andExpect(jsonPath("$.code").value("CSV_TOO_LARGE"));
        String row = "CARD_PAYMENT,Current,2026-12-01 09:00:00,2026-12-01 09:00:00,Bar,-1.00,0.00,EUR,COMPLETED,\n";
        user.postCsv(base, REVOLUT_HEADER + row.repeat(20_001))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("too many rows")))
                .andExpect(jsonPath("$.code").value("CSV_TOO_MANY_ROWS"))
                .andExpect(jsonPath("$.maxRows").value(20_000));
        // A file the chosen format does not recognise (docs/statement-adapters.md).
        user.postCsv(base, "Date,Text\n2026-01-01,x\n")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STATEMENT_FORMAT_MISMATCH"))
                .andExpect(jsonPath("$.format").value("REVOLUT"));
        user.postCsv(base, "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CSV_EMPTY"));
        user.postCsv(base, "\"unclosed\n")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CSV_INVALID"));
        user.postCsv("/api/bank-imports?preset=GENERIC&accountId=" + revolut, REVOLUT)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GENERIC_NEEDS_MAPPING"));
        user.postCsv("/api/bank-imports?preset=REVOLUT&mappingId=1&accountId=" + revolut, REVOLUT)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MAPPING_OR_PRESET_REQUIRED"));
        user.postCsv("/api/bank-imports?accountId=" + revolut, "Data;Importo\n01/12/2026;-1,00\n")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STATEMENT_FORMAT_UNKNOWN"));
        user.postCsv("/api/bank-imports?preset=NOPE&accountId=" + revolut, REVOLUT)
                .andExpect(status().isBadRequest());
        user.postCsv("/api/bank-imports?preset=REVOLUT&accountId=999999999", REVOLUT)
                .andExpect(status().isNotFound());

        // Rows in another currency, or unreadable, are row errors shown in the review.
        upload(
                        user,
                        revolut,
                        REVOLUT_HEADER
                                + "CARD_PAYMENT,Current,2026-12-01 09:00:00,2026-12-01 09:00:00,Bar,-1.00,0.00,EUR,COMPLETED,\n"
                                + "CARD_PAYMENT,Current,2026-12-01 09:00:00,2026-12-01 09:00:00,NYC,-9.00,0.00,USD,COMPLETED,\n"
                                + "CARD_PAYMENT,Current,01/12/2026,2026-12-01 09:00:00,Bad date,-9.00,0.00,EUR,COMPLETED,\n")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.counts.total").value(1))
                .andExpect(jsonPath("$.errors[*].row", contains(3, 4)))
                .andExpect(jsonPath("$.errors[0].message", containsString("USD")));
    }

    @Test
    void mappingsCanBeSavedAndPresetsListed() throws Exception {
        user.get("/api/bank-mappings/presets")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].preset", contains("REVOLUT", "REVOLUT_REPORT", "TRADE_REPUBLIC", "GENERIC")))
                .andExpect(jsonPath("$[0].settings.dateColumn").value("Started Date"))
                .andExpect(jsonPath("$[0].settings.keepStates", contains("COMPLETED")))
                .andExpect(jsonPath("$[1].settings").doesNotExist())
                .andExpect(jsonPath("$[2].settings").doesNotExist())
                .andExpect(jsonPath("$[3].settings").doesNotExist());

        String italian = """
                {"name":"Banca","preset":"GENERIC","settings":{
                  "delimiter":";","decimalSeparator":",","dateFormat":"dd/MM/yyyy","headerRow":2,
                  "dateColumn":"Data contabile","debitColumn":"Uscite","creditColumn":"Entrate",
                  "descriptionColumn":"Descrizione"}}""";
        long mapping = id(user.post("/api/bank-mappings", italian)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.settings.debitColumn").value("Uscite"))
                .andExpect(jsonPath("$.accountId").doesNotExist()));
        user.post("/api/bank-mappings", italian.replace("Banca", "BANCA"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_NAME"));
        // Either an amount column or debit/credit columns; a valid date format; a known decimal separator.
        user.post(
                        "/api/bank-mappings",
                        italian.replace("Banca", "B2")
                                .replace("\"debitColumn\"", "\"amountColumn\":\"X\",\"debitColumn\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MAPPING_AMOUNT_COLUMNS"));
        user.post("/api/bank-mappings", italian.replace("Banca", "B3").replace("dd/MM/yyyy", "dd/MM/yyyy {"))
                .andExpect(status().isBadRequest());
        // A pattern that cannot give a full date is refused at save, not at upload.
        user.post("/api/bank-mappings", italian.replace("Banca", "B5").replace("dd/MM/yyyy", "dd/MM"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("full date")))
                .andExpect(jsonPath("$.code").value("MAPPING_INVALID_DATE_PATTERN"));
        long withTime = id(user.post(
                        "/api/bank-mappings",
                        italian.replace("Banca", "B6").replace("dd/MM/yyyy", "yyyy-MM-dd'T'HH:mm:ss"))
                .andExpect(status().isCreated()));
        user.delete("/api/bank-mappings/" + withTime).andExpect(status().isNoContent());
        user.post(
                        "/api/bank-mappings",
                        italian.replace("Banca", "B4")
                                .replace("\"decimalSeparator\":\",\"", "\"decimalSeparator\":\"x\""))
                .andExpect(status().isBadRequest())
                .andExpect(
                        jsonPath("$.fieldErrors['settings.decimalSeparator']").exists());

        long account = account(user, "Conto", "EUR");
        user.put(
                        "/api/bank-mappings/" + mapping,
                        italian.replace("\"preset\"", "\"accountId\":" + account + ",\"preset\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(account));
        user.get("/api/bank-mappings")
                .andExpect(jsonPath("$[0].settings.headerRow").value(2));

        ResultActions imported = user.postCsv(
                        "/api/bank-imports?accountId=" + account + "&mappingId=" + mapping,
                        "Estratto conto;;;;\nData contabile;Data valuta;Descrizione;Uscite;Entrate\n"
                                + "08/12/2026;08/12/2026;PAGAMENTO POS ESSELUNGA;1.234,56;\n"
                                + "09/12/2026;09/12/2026;STIPENDIO;;2.000,00\n")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rows[0].amount").value(-1234.56))
                .andExpect(jsonPath("$.rows[1].amount").value(2000.00))
                .andExpect(jsonPath("$.rows[1].kind").value("INCOME"));

        // Imports keep their own copy of the mapping.
        user.delete("/api/bank-mappings/" + mapping).andExpect(status().isNoContent());
        user.get("/api/bank-imports/" + id(imported))
                .andExpect(jsonPath("$.mappingName").value("Banca"));
        user.get("/api/bank-mappings").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void anotherUserGetsNotFoundEverywhere() throws Exception {
        long groceries = category(user, "Spesa");
        long rule =
                id(user.post("/api/category-rules", """
                        {"pattern":"esselunga","match":"CONTAINS","categoryId":%d}""".formatted(groceries)).andExpect(status().isCreated()));
        long mapping = id(user.post("/api/bank-mappings", """
                        {"name":"Revolut","preset":"REVOLUT","settings":{"delimiter":",","decimalSeparator":".",
                         "dateFormat":"yyyy-MM-dd HH:mm:ss","dateColumn":"Completed Date","amountColumn":"Amount"}}""").andExpect(status().isCreated()));
        ResultActions uploaded = upload(user, revolut, REVOLUT).andExpect(status().isCreated());
        long importId = id(uploaded);
        long row = rowId(uploaded, 2);

        Api.User other = new Api(mvc).newUser();
        long otherAccount = account(other, "Mio", "EUR");
        long otherImport = uploaded(other, otherAccount, REVOLUT);

        other.get("/api/bank-imports/" + importId).andExpect(status().isNotFound());
        other.patch("/api/bank-imports/" + importId + "/rows", rows(accept(row, "EXPENSE")))
                .andExpect(status().isNotFound());
        other.post("/api/bank-imports/" + importId + "/commit", "").andExpect(status().isNotFound());
        other.delete("/api/bank-imports/" + importId).andExpect(status().isNotFound());
        other.get("/api/bank-imports").andExpect(jsonPath("$", hasSize(1)));
        // Their own import, with the user's row, category or account.
        other.patch("/api/bank-imports/" + otherImport + "/rows", rows(accept(row, "EXPENSE")))
                .andExpect(status().isNotFound());
        ResultActions otherRows = other.get("/api/bank-imports/" + otherImport);
        other.patch(
                        "/api/bank-imports/" + otherImport + "/rows",
                        rows(accept(rowId(otherRows, 2), "EXPENSE").replace("}", ",\"categoryId\":" + groceries + "}")))
                .andExpect(status().isNotFound());
        other.patch(
                        "/api/bank-imports/" + otherImport + "/rows",
                        rows(accept(rowId(otherRows, 4), "TRANSFER")
                                .replace("}", ",\"transferAccountId\":" + broker + "}")))
                .andExpect(status().isNotFound());
        // Uploading into the user's account or with the user's mapping.
        upload(other, revolut, REVOLUT).andExpect(status().isNotFound());
        other.postCsv("/api/bank-imports?accountId=" + otherAccount + "&mappingId=" + mapping, REVOLUT)
                .andExpect(status().isNotFound());
        // Mappings and rules.
        other.get("/api/bank-mappings").andExpect(jsonPath("$", hasSize(0)));
        other.put("/api/bank-mappings/" + mapping, """
                        {"name":"x","settings":{"delimiter":",","decimalSeparator":".","dateFormat":"yyyy-MM-dd",
                         "dateColumn":"d","amountColumn":"a"}}""").andExpect(status().isNotFound());
        other.delete("/api/bank-mappings/" + mapping).andExpect(status().isNotFound());
        other.post("/api/bank-mappings", """
                        {"name":"x","accountId":%d,"settings":{"delimiter":",","decimalSeparator":".",
                         "dateFormat":"yyyy-MM-dd","dateColumn":"d","amountColumn":"a"}}""".formatted(revolut)).andExpect(status().isNotFound());
        other.get("/api/category-rules").andExpect(jsonPath("$", hasSize(0)));
        other.put("/api/category-rules/" + rule, """
                        {"pattern":"x","match":"CONTAINS","categoryId":%d}""".formatted(groceries)).andExpect(status().isNotFound());
        other.delete("/api/category-rules/" + rule).andExpect(status().isNotFound());
        other.post("/api/category-rules", """
                        {"pattern":"x","match":"CONTAINS","categoryId":%d}""".formatted(groceries)).andExpect(status().isNotFound());

        // The user's own data is untouched.
        user.get("/api/bank-imports/" + importId)
                .andExpect(jsonPath("$.counts.pending").value(5));
        user.get("/api/bank-mappings").andExpect(jsonPath("$", hasSize(1)));
        user.get("/api/category-rules").andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void deletingACategoryOrAnEmptyAccountTakesItsRulesAndImportsAlong() throws Exception {
        long groceries = category(user, "Spesa");
        user.post("/api/category-rules", """
                        {"pattern":"esselunga","match":"CONTAINS","categoryId":%d}""".formatted(groceries)).andExpect(status().isCreated());
        long importId = uploaded(user, revolut, REVOLUT);
        user.get("/api/bank-imports/" + importId)
                .andExpect(jsonPath("$.rows[0].categoryId").value(groceries));

        user.delete("/api/categories/" + groceries).andExpect(status().isNoContent());
        user.get("/api/category-rules").andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/bank-imports/" + importId)
                .andExpect(jsonPath("$.rows[0].categoryId").doesNotExist());

        // The account has no postings (nothing was committed), so it can go, with its import.
        user.delete("/api/accounts/" + revolut).andExpect(status().isNoContent());
        user.get("/api/bank-imports/" + importId).andExpect(status().isNotFound());
    }

    @Test
    void everyEndpointNeedsALogin() throws Exception {
        for (String path : List.of(
                "/api/bank-imports",
                "/api/bank-imports/1",
                "/api/bank-mappings",
                "/api/bank-mappings/presets",
                "/api/category-rules")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void withoutAJevKeyNothingIsSuggested() throws Exception {
        long importId = id(upload(user, revolut, REVOLUT)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantAvailable").value(false))
                .andExpect(jsonPath("$.rows[0].suggestionProbability").doesNotExist())
                .andExpect(jsonPath("$.rows[0].suggestionFit").doesNotExist())
                .andExpect(jsonPath("$.rows[0].suggestionAlternatives", hasSize(0)))
                .andExpect(jsonPath("$.rows[0].suggestionUnsure").value(false)));

        user.post("/api/bank-imports/" + importId + "/suggest", "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ASSISTANT_NOT_CONFIGURED"));
        // Another user's import is still not found.
        new Api(mvc)
                .newUser()
                .post("/api/bank-imports/" + importId + "/suggest", "")
                .andExpect(status().isNotFound());
    }
}
