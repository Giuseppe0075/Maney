package com.giuseppesica.maney.bankimport;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.bankimport.model.BankImportRow;
import com.giuseppesica.maney.bankimport.model.BankImportRowRepository;
import com.giuseppesica.maney.bankimport.model.RowStatus;
import com.giuseppesica.maney.bankimport.service.JevAnswer;
import com.giuseppesica.maney.bankimport.service.JevClient;
import com.giuseppesica.maney.bankimport.service.JevException;
import com.giuseppesica.maney.bankimport.service.JevRequest;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/**
 * Jev suggestions end to end against a real Postgres, with a fake {@link JevClient} that answers from the row's
 * description (no key is set in tests, so the real client does not exist). The case without a client is in
 * {@link BankImportIntegrationTest}, which runs without this fake.
 */
@SpringBootTest(properties = {TestUsers.ALLOW_LIST, "maney.jev.deadline=3s"})
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, JevSuggestionsIntegrationTest.FakeJevConfig.class})
class JevSuggestionsIntegrationTest {

    private static final String REVOLUT_HEADER =
            "Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance\n";

    private static final String REVOLUT = REVOLUT_HEADER
            + "CARD_PAYMENT,Current,2026-12-01 18:00:00,2026-12-02 10:28:16,Esselunga,-55.65,0.00,EUR,COMPLETED,944.35\n"
            + "CARD_PAYMENT,Current,2026-12-03 12:00:00,2026-12-03 12:00:05,Amazon.it*AB12CD,-10.00,0.50,EUR,COMPLETED,933.85\n"
            + "TRANSFER,Current,2026-12-04 09:00:00,2026-12-04 09:00:01,To Trade Republic,-100.00,0.00,EUR,COMPLETED,833.85\n"
            + "CARD_PAYMENT,Current,2026-12-06 08:00:00,2026-12-06 08:30:00,Bar Centrale,-2.50,0.00,EUR,COMPLETED,831.35\n"
            + "CARD_PAYMENT,Current,2026-12-07 20:00:00,2026-12-07 21:00:00,Ristorante Da Mario,-30.00,0.00,EUR,COMPLETED,801.35\n";

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeJevConfig {

        @Bean
        FakeJev fakeJev() {
            return new FakeJev();
        }
    }

    /** Answers with {@link #answers} and records every request. */
    static class FakeJev implements JevClient {

        final List<JevRequest> requests = new CopyOnWriteArrayList<>();
        volatile Function<JevRequest, JevAnswer> answers = FakeJev::byDescription;

        @Override
        public JevAnswer ask(JevRequest request) {
            requests.add(request);
            return answers.apply(request);
        }

        static String description(JevRequest request) {
            return (String) transaction(request).get("description");
        }

        @SuppressWarnings("unchecked")
        static Map<String, Object> transaction(JevRequest request) {
            return (Map<String, Object>) request.state().get("transaction");
        }

        static JevAnswer answer(String choice, Map<String, Double> probabilities, double fit) {
            return new JevAnswer(
                    "jev-1.14.0",
                    Map.of(
                            "category", new JevAnswer.Result("choice", choice, probabilities, null),
                            "fits", new JevAnswer.Result("noul", null, Map.of(), fit)));
        }

        /** Bar → a confident pick; restaurant → an unsure one; Amazon → nothing fits; anything else → Altro. */
        static JevAnswer byDescription(JevRequest request) {
            String description = description(request);
            if (description.startsWith("Bar")) {
                return answer(
                        "Mangiate e Bevute",
                        Map.of("Mangiate e Bevute", 0.87, "Spesa", 0.08, "Divertimento", 0.05),
                        0.95);
            }
            if (description.startsWith("Ristorante")) {
                return answer("Mangiate e Bevute", Map.of("Mangiate e Bevute", 0.30, "Viaggi", 0.25), 0.9);
            }
            if (description.startsWith("Mario Rossi")) {
                // Money to a person: the statement cannot say what for, so only a weak pick.
                return answer("Mangiate e Bevute", Map.of("Mangiate e Bevute", 0.5, "Regali", 0.3), 0.75);
            }
            if (description.startsWith("Amazon")) {
                return answer("Tecnologia", Map.of("Tecnologia", 0.6, "Altro", 0.4), 0.1);
            }
            return answer("Altro", Map.of("Altro", 0.9), 0.9);
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private FakeJev jev;

    @Autowired
    private BankImportRowRepository rowRepository;

    private Api.User user;
    private long revolut;
    private Map<String, Long> categories;

    @BeforeEach
    void setUp() throws Exception {
        jev.requests.clear();
        jev.answers = FakeJev::byDescription;
        user = new Api(mvc).newUser();
        revolut = account(user, "Revolut");
        account(user, "Trade Republic");
        categories = categories(user);
    }

    private static long account(Api.User owner, String name) throws Exception {
        return id(owner.post("/api/accounts", """
                        {"name":"%s","type":"CHECKING","currency":"EUR"}""".formatted(name)).andExpect(status().isCreated()));
    }

    /** The user's top-level categories (the defaults every user starts with) by name. */
    private static Map<String, Long> categories(Api.User owner) throws Exception {
        ResultActions list = owner.get("/api/categories").andExpect(status().isOk());
        List<String> names = read(list, "$[*].name");
        List<Number> ids = read(list, "$[*].id");
        Map<String, Long> byName = new HashMap<>();
        for (int i = 0; i < names.size(); i++) {
            byName.put(names.get(i), ids.get(i).longValue());
        }
        return byName;
    }

    private ResultActions upload(Api.User owner, long accountId, String csv) throws Exception {
        return owner.postCsv("/api/bank-imports?preset=REVOLUT&fileName=revolut.csv&accountId=" + accountId, csv)
                .andExpect(status().isCreated());
    }

    private static long rowId(ResultActions result, int rowNumber) throws Exception {
        List<Number> ids = read(result, "$.rows[?(@.rowNumber == " + rowNumber + ")].id");
        return ids.getFirst().longValue();
    }

    private ResultActions suggest(Api.User owner, long importId) throws Exception {
        return owner.post("/api/bank-imports/" + importId + "/suggest", "");
    }

    private JevRequest requestAbout(String description) {
        return jev.requests.stream()
                .filter(r -> description.equals(FakeJev.description(r)))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void suggestFillsTheRowsNoRuleMatchedAndSendsHintsAndExamples() throws Exception {
        long groceries = categories.get("Spesa");
        long food = categories.get("Mangiate e Bevute");
        long tech = categories.get("Tecnologia");
        user.post("/api/category-rules", """
                        {"pattern":"esselunga","match":"CONTAINS","categoryId":%d}""".formatted(groceries)).andExpect(status().isCreated());
        // History: makes the Amazon row a HISTORY guess, and is an example of Tecnologia.
        user.post("/api/transactions", """
                        {"date":"2026-10-01","kind":"EXPENSE","amount":20,"fromAccountId":%d,"categoryId":%d,"note":"Amazon"}""".formatted(revolut, tech)).andExpect(status().isCreated());
        user.put("/api/categories/" + food, """
                        {"name":"Mangiate e Bevute","emoji":"🍸","hint":" bar e ristoranti, non la spesa "}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hint").value("bar e ristoranti, non la spesa"));

        ResultActions uploaded = upload(user, revolut, REVOLUT)
                .andExpect(jsonPath("$.assistantAvailable").value(true))
                .andExpect(jsonPath("$.rows[1].suggestionSource").value("HISTORY"))
                .andExpect(jsonPath("$.rows[1].suggestionAlternatives", hasSize(0)));
        long importId = id(uploaded);

        suggest(user, importId)
                .andExpect(status().isOk())
                // Amazon (a history guess), Bar and Ristorante; not the rule's Esselunga, not the transfer.
                .andExpect(jsonPath("$.asked").value(3))
                .andExpect(jsonPath("$.suggested").value(1))
                .andExpect(jsonPath("$.failed").value(0))
                .andExpect(jsonPath("$.problem").doesNotExist())
                .andExpect(jsonPath("$.bankImport.assistantAvailable").value(true))
                // The rule's row is untouched.
                .andExpect(jsonPath("$.bankImport.rows[0].suggestionSource").value("RULE"))
                .andExpect(jsonPath("$.bankImport.rows[0].categoryId").value(groceries))
                .andExpect(jsonPath("$.bankImport.rows[0].suggestionFit").doesNotExist())
                .andExpect(jsonPath("$.bankImport.rows[0].suggestionUnsure").value(false))
                .andExpect(jsonPath("$.bankImport.rows[1].suggestionUnsure").value(true))
                .andExpect(jsonPath("$.bankImport.rows[2].suggestionUnsure").value(false))
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionUnsure").value(false))
                .andExpect(jsonPath("$.bankImport.rows[4].suggestionUnsure").value(true))
                // Nothing fits: Jev replaces the history guess with no category, keeping its guesses.
                .andExpect(jsonPath("$.bankImport.rows[1].suggestionSource").value("NONE"))
                .andExpect(jsonPath("$.bankImport.rows[1].categoryId").doesNotExist())
                .andExpect(
                        jsonPath("$.bankImport.rows[1].suggestionProbability").doesNotExist())
                .andExpect(jsonPath("$.bankImport.rows[1].suggestionFit").value(0.1))
                .andExpect(jsonPath("$.bankImport.rows[1].suggestionAlternatives[0].categoryId")
                        .value(tech))
                // The transfer is untouched.
                .andExpect(jsonPath("$.bankImport.rows[2].kind").value("TRANSFER"))
                .andExpect(jsonPath("$.bankImport.rows[2].suggestionFit").doesNotExist())
                .andExpect(jsonPath("$.bankImport.rows[2].suggestionAlternatives", hasSize(0)))
                // A confident pick.
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionSource").value("JEV"))
                .andExpect(jsonPath("$.bankImport.rows[3].categoryId").value(food))
                .andExpect(jsonPath("$.bankImport.rows[3].status").value("PENDING"))
                .andExpect(
                        jsonPath("$.bankImport.rows[3].suggestionProbability").value(0.87))
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionFit").value(0.95))
                .andExpect(jsonPath(
                        "$.bankImport.rows[3].suggestionAlternatives[*].categoryId",
                        contains((int) groceries, categories.get("Divertimento").intValue())))
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionAlternatives[*].probability", contains(0.08, 0.05)))
                // An unsure pick: only guesses, the top one included.
                .andExpect(jsonPath("$.bankImport.rows[4].suggestionSource").value("NONE"))
                .andExpect(jsonPath("$.bankImport.rows[4].categoryId").doesNotExist())
                .andExpect(jsonPath(
                        "$.bankImport.rows[4].suggestionAlternatives[*].categoryId",
                        contains((int) food, categories.get("Viaggi").intValue())));

        assertThat(jev.requests).hasSize(3);
        JevRequest bar = requestAbout("Bar Centrale");
        // The row's text, amount and direction only: no date, balance or account.
        assertThat(FakeJev.transaction(bar))
                .isEqualTo(Map.of("description", "Bar Centrale", "amount", "2.50 EUR", "direction", "money out"));
        Map<String, Object> criteria = bar.questions().get("category").criteria();
        assertThat(criteria.get("Mangiate e Bevute")).isEqualTo(Map.of("what", "bar e ristoranti, non la spesa"));
        assertThat(criteria.get("Tecnologia")).isEqualTo(Map.of("examples", List.of("Amazon")));
        assertThat(criteria).containsEntry("Regali", null);
        // Tecnologia is the only category used by an expense: offered first.
        assertThat(criteria.keySet()).first().isEqualTo("Tecnologia");
        // Stipendio is unused, so it is offered to expenses too.
        assertThat(criteria).containsKey("Stipendio");
        assertThat(bar.questions().get("fits").type()).isEqualTo("noul");
        @SuppressWarnings("unchecked")
        Map<String, Object> fitsInstructions =
                (Map<String, Object>) bar.questions().get("fits").instructions();
        assertThat(fitsInstructions.get("my_categories")).isEqualTo(criteria);

        // The same import read again carries the suggestions; asking again asks the JEV row again.
        user.get("/api/bank-imports/" + importId)
                .andExpect(jsonPath("$.rows[3].suggestionSource").value("JEV"))
                .andExpect(jsonPath("$.rows[3].suggestionProbability").value(0.87));
        jev.requests.clear();
        suggest(user, importId)
                .andExpect(jsonPath("$.asked").value(3))
                .andExpect(jsonPath("$.suggested").value(1));
    }

    @Test
    void reviewedAndDuplicateRowsAreNotAsked() throws Exception {
        long importId = id(upload(user, revolut, REVOLUT));
        // The second statement repeats the first and adds one row: the repeated rows are duplicates.
        long secondId = id(
                upload(
                        user,
                        revolut,
                        REVOLUT
                                + "CARD_PAYMENT,Current,2026-12-08 20:00:00,2026-12-08 21:00:00,Bar Sport,-3.00,0.00,EUR,COMPLETED,798.35\n"));

        suggest(user, secondId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asked").value(1))
                .andExpect(jsonPath("$.suggested").value(1))
                .andExpect(jsonPath("$.bankImport.counts.duplicates").value(5))
                .andExpect(jsonPath("$.bankImport.rows[?(@.status == 'DUPLICATE')].suggestionSource", hasSize(5)))
                .andExpect(jsonPath("$.bankImport.rows[5].suggestionSource").value("JEV"));
        assertThat(jev.requests).extracting(FakeJev::description).containsExactly("Bar Sport");

        // A row the user skipped is not asked either.
        ResultActions first = user.get("/api/bank-imports/" + importId);
        user.patch("/api/bank-imports/" + importId + "/rows", """
                        {"rows":[{"rowId":%d,"status":"SKIPPED","kind":"EXPENSE"}]}""".formatted(rowId(first, 5)))
                .andExpect(status().isOk());
        jev.requests.clear();
        suggest(user, importId).andExpect(jsonPath("$.asked").value(3));
        assertThat(jev.requests)
                .extracting(FakeJev::description)
                .containsExactlyInAnyOrder("Esselunga", "Amazon.it*AB12CD", "Ristorante Da Mario");
    }

    @Test
    void aRowReviewedWhileJevAnswersKeepsTheUsersChoice() throws Exception {
        ResultActions uploaded = upload(user, revolut, REVOLUT);
        long importId = id(uploaded);
        long barRow = rowId(uploaded, 5);
        long sport = categories.get("Sport");
        jev.answers = request -> {
            if ("Bar Centrale".equals(FakeJev.description(request))) {
                // The user accepts the row with another category before Jev's answer is written.
                BankImportRow row = rowRepository.findById(barRow).orElseThrow();
                row.setStatus(RowStatus.ACCEPTED);
                row.setCategoryId(sport);
                rowRepository.save(row);
            }
            return FakeJev.byDescription(request);
        };

        suggest(user, importId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asked").value(4))
                // Esselunga (no rule here) gets Altro; the Bar row's answer is dropped.
                .andExpect(jsonPath("$.suggested").value(1))
                .andExpect(jsonPath("$.failed").value(0))
                .andExpect(jsonPath("$.bankImport.rows[3].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.bankImport.rows[3].categoryId").value(sport))
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionSource").value("NONE"))
                .andExpect(
                        jsonPath("$.bankImport.rows[3].suggestionProbability").doesNotExist())
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionAlternatives", hasSize(0)))
                // The others got their answers.
                .andExpect(jsonPath("$.bankImport.rows[4].suggestionFit").value(0.9));
    }

    @Test
    void failuresLeaveTheRowsAsTheyWere() throws Exception {
        long tech = categories.get("Tecnologia");
        user.post("/api/transactions", """
                        {"date":"2026-10-01","kind":"EXPENSE","amount":20,"fromAccountId":%d,"categoryId":%d,"note":"Amazon"}""".formatted(revolut, tech)).andExpect(status().isCreated());
        long importId = id(upload(user, revolut, REVOLUT));
        jev.answers = request -> {
            throw new JevException(JevException.Kind.TIMEOUT, "Jev did not answer in time");
        };

        suggest(user, importId)
                .andExpect(status().isOk())
                // Esselunga too: no rule in this test.
                .andExpect(jsonPath("$.asked").value(4))
                .andExpect(jsonPath("$.suggested").value(0))
                .andExpect(jsonPath("$.failed").value(4))
                .andExpect(jsonPath("$.problem").value("Jev did not answer in time"))
                .andExpect(jsonPath("$.bankImport.rows[1].suggestionSource").value("HISTORY"))
                .andExpect(jsonPath("$.bankImport.rows[1].categoryId").value(tech))
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionSource").value("NONE"))
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionFit").doesNotExist())
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionUnsure").value(false));

        // Some failures only: no problem. A choice that was not offered counts as a failure.
        jev.answers = request -> "Bar Centrale".equals(FakeJev.description(request))
                ? FakeJev.answer("Not a category", Map.of("Not a category", 0.9), 0.9)
                : FakeJev.byDescription(request);
        suggest(user, importId)
                .andExpect(jsonPath("$.failed").value(1))
                .andExpect(jsonPath("$.problem").doesNotExist())
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionSource").value("NONE"))
                .andExpect(jsonPath("$.bankImport.rows[4].suggestionFit").value(0.9));
    }

    @Test
    void aRefusedRequestStopsTheCall() throws Exception {
        long importId = id(upload(user, revolut, REVOLUT));
        jev.answers = request -> {
            throw new JevException(JevException.Kind.REFUSED, "OpenRouter: not enough credits");
        };

        suggest(user, importId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asked").value(4))
                .andExpect(jsonPath("$.suggested").value(0))
                .andExpect(jsonPath("$.failed").value(4))
                .andExpect(jsonPath("$.problem").value("OpenRouter: not enough credits"));
    }

    @Test
    void onlyTheOwnerCanAskAndOnlyWhileInReview() throws Exception {
        ResultActions uploaded = upload(
                user,
                revolut,
                REVOLUT_HEADER
                        + "CARD_PAYMENT,Current,2026-12-06 08:00:00,2026-12-06 08:30:00,Bar Centrale,-2.50,0.00,EUR,COMPLETED,831.35\n");
        long importId = id(uploaded);

        Api.User other = new Api(mvc).newUser();
        suggest(other, importId).andExpect(status().isNotFound());

        user.patch("/api/bank-imports/" + importId + "/rows", """
                        {"rows":[{"rowId":%d,"status":"ACCEPTED","kind":"EXPENSE","categoryId":%d}]}""".formatted(
                                rowId(uploaded, 2), categories.get("Altro")))
                .andExpect(status().isOk());
        user.post("/api/bank-imports/" + importId + "/commit", "").andExpect(status().isOk());
        suggest(user, importId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_NOT_OPEN"))
                .andExpect(jsonPath("$.importStatus").value("COMMITTED"));
        assertThat(jev.requests).isEmpty();
    }

    @Test
    void committedRowsBecomeExamplesOfTheirCategory() throws Exception {
        long food = categories.get("Mangiate e Bevute");
        ResultActions uploaded = upload(
                user,
                revolut,
                REVOLUT_HEADER
                        + "CARD_PAYMENT,Current,2026-12-06 08:00:00,2026-12-06 08:30:00,Bar Centrale,-2.50,0.00,EUR,COMPLETED,831.35\n");
        long importId = id(uploaded);
        user.patch("/api/bank-imports/" + importId + "/rows", """
                        {"rows":[{"rowId":%d,"status":"ACCEPTED","kind":"EXPENSE","categoryId":%d,"note":"Caffè"}]}""".formatted(rowId(uploaded, 2), food))
                .andExpect(status().isOk());
        user.post("/api/bank-imports/" + importId + "/commit", "").andExpect(status().isOk());

        long next = id(
                upload(
                        user,
                        revolut,
                        REVOLUT_HEADER
                                + "CARD_PAYMENT,Current,2026-12-09 08:00:00,2026-12-09 08:30:00,Bar Sport,-3.00,0.00,EUR,COMPLETED,828.35\n"));
        suggest(user, next).andExpect(status().isOk());

        // The bank text first, then the note of the same transaction.
        assertThat(requestAbout("Bar Sport")
                        .questions()
                        .get("category")
                        .criteria()
                        .get("Mangiate e Bevute"))
                .isEqualTo(Map.of("examples", List.of("Bar Centrale", "Caffè")));
    }

    @Test
    void unsureRowsAreNeverLearnedFrom() throws Exception {
        long food = categories.get("Mangiate e Bevute");
        ResultActions uploaded = upload(
                user,
                revolut,
                REVOLUT_HEADER
                        + "CARD_PAYMENT,Current,2026-12-06 08:00:00,2026-12-06 08:30:00,Bar Centrale,-2.50,0.00,EUR,COMPLETED,831.35\n"
                        + "TRANSFER,Current,2026-12-07 20:00:00,2026-12-07 20:00:01,Mario Rossi,-25.00,0.00,EUR,COMPLETED,806.35\n");
        long importId = id(uploaded);
        suggest(user, importId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bankImport.rows[0].suggestionSource").value("JEV"))
                .andExpect(jsonPath("$.bankImport.rows[0].suggestionUnsure").value(false))
                // A weak pick: pre-filled, but unsure.
                .andExpect(jsonPath("$.bankImport.rows[1].suggestionSource").value("JEV"))
                .andExpect(jsonPath("$.bankImport.rows[1].categoryId").value(food))
                .andExpect(jsonPath("$.bankImport.rows[1].suggestionUnsure").value(true));
        // The user files both under the same category; the unsure one still must not become context.
        user.patch("/api/bank-imports/" + importId + "/rows", """
                        {"rows":[{"rowId":%d,"status":"ACCEPTED","kind":"EXPENSE","categoryId":%d},
                                 {"rowId":%d,"status":"ACCEPTED","kind":"EXPENSE","categoryId":%d}]}""".formatted(
                                rowId(uploaded, 2), food, rowId(uploaded, 3), food))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[1].suggestionUnsure").value(true));
        user.post("/api/bank-imports/" + importId + "/commit", "").andExpect(status().isOk());

        ResultActions next = upload(
                        user,
                        revolut,
                        REVOLUT_HEADER
                                + "CARD_PAYMENT,Current,2026-12-09 08:00:00,2026-12-09 08:30:00,Bar Centrale,-3.00,0.00,EUR,COMPLETED,803.35\n"
                                + "TRANSFER,Current,2026-12-10 20:00:00,2026-12-10 20:00:01,Mario Rossi,-40.00,0.00,EUR,COMPLETED,763.35\n")
                // History learns from the sure row only.
                .andExpect(jsonPath("$.rows[0].suggestionSource").value("HISTORY"))
                .andExpect(jsonPath("$.rows[0].categoryId").value(food))
                .andExpect(jsonPath("$.rows[1].suggestionSource").value("NONE"))
                .andExpect(jsonPath("$.rows[1].categoryId").doesNotExist());
        jev.requests.clear();
        suggest(user, id(next)).andExpect(status().isOk());

        // Neither the bank row nor the note of the unsure row's transaction is an example.
        assertThat(requestAbout("Mario Rossi")
                        .questions()
                        .get("category")
                        .criteria()
                        .get("Mangiate e Bevute"))
                .isEqualTo(Map.of("examples", List.of("Bar Centrale")));
    }

    @Test
    void aRowTheUserChangedIsNeverAskedAgain() throws Exception {
        ResultActions uploaded = upload(user, revolut, REVOLUT);
        long importId = id(uploaded);
        long sport = categories.get("Sport");
        // The review autosaves a new category on a row that stays pending.
        user.patch("/api/bank-imports/" + importId + "/rows", """
                        {"rows":[{"rowId":%d,"status":"PENDING","kind":"EXPENSE","categoryId":%d}]}""".formatted(rowId(uploaded, 5), sport))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[3].userDecided").value(true))
                .andExpect(jsonPath("$.rows[4].userDecided").value(false));

        suggest(user, importId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asked").value(3))
                .andExpect(jsonPath("$.bankImport.rows[3].categoryId").value(sport))
                .andExpect(jsonPath("$.bankImport.rows[3].status").value("PENDING"))
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionSource").value("NONE"))
                .andExpect(jsonPath("$.bankImport.rows[3].suggestionFit").doesNotExist());
        assertThat(jev.requests).extracting(FakeJev::description).doesNotContain("Bar Centrale");
    }

    @Test
    void pastTheDeadlineNoRequestIsStarted() throws Exception {
        StringBuilder csv = new StringBuilder(REVOLUT_HEADER);
        for (int n = 1; n <= 10; n++) {
            csv.append(
                    "CARD_PAYMENT,Current,2026-12-%02d 08:00:00,2026-12-%02d 08:30:00,Negozio %d,-%d.00,0.00,EUR,COMPLETED,\n"
                            .formatted(n, n, n, n));
        }
        long importId = id(upload(user, revolut, csv.toString()));
        // Every answer takes longer than the 3 s deadline: the first 6 (the concurrency) start, the rest never do.
        jev.answers = request -> {
            try {
                Thread.sleep(3_500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return FakeJev.byDescription(request);
        };

        suggest(user, importId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asked").value(6))
                .andExpect(jsonPath("$.suggested").value(6))
                .andExpect(jsonPath("$.failed").value(0))
                .andExpect(jsonPath("$.notAsked").value(4))
                .andExpect(jsonPath("$.problem").value("Jev ran out of time: ask again for the remaining 4 rows"))
                .andExpect(jsonPath("$.bankImport.rows[?(@.suggestionSource == 'JEV')]", hasSize(6)));
        assertThat(jev.requests).hasSize(6);
    }

    @Test
    void aSecondCallForTheSameImportIsRefusedWhileTheFirstRuns() throws Exception {
        long importId = id(upload(user, revolut, REVOLUT));
        AtomicBoolean first = new AtomicBoolean(true);
        AtomicReference<MvcResult> second = new AtomicReference<>();
        jev.answers = request -> {
            if (first.getAndSet(false)) {
                try {
                    second.set(suggest(user, importId).andReturn());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            return FakeJev.byDescription(request);
        };

        suggest(user, importId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asked").value(4));

        assertThat(second.get().getResponse().getStatus()).isEqualTo(409);
        assertThat(second.get().getResponse().getContentAsString()).contains("\"code\":\"SUGGESTION_RUNNING\"");
        // Released once the first call is over.
        jev.answers = FakeJev::byDescription;
        suggest(user, importId).andExpect(status().isOk());
    }

    @Test
    void anotherUsersCategoriesHintsAndHistoryAreNeverSent() throws Exception {
        Api.User other = new Api(mvc).newUser();
        long otherAccount = account(other, "Conto di B");
        long secret = id(other.post("/api/categories", """
                        {"name":"Categoria Segreta Di B","hint":"suggerimento segreto di B"}""").andExpect(status().isCreated()));
        other.post("/api/transactions", """
                        {"date":"2026-10-01","kind":"EXPENSE","amount":20,"fromAccountId":%d,"categoryId":%d,"note":"Nota privata di B"}""".formatted(otherAccount, secret)).andExpect(status().isCreated());
        ResultActions otherUpload = upload(
                other,
                otherAccount,
                REVOLUT_HEADER
                        + "CARD_PAYMENT,Current,2026-12-06 08:00:00,2026-12-06 08:30:00,Negozio Privato Di B,-2.50,0.00,EUR,COMPLETED,\n");
        long otherImport = id(otherUpload);
        other.patch("/api/bank-imports/" + otherImport + "/rows", """
                        {"rows":[{"rowId":%d,"status":"ACCEPTED","kind":"EXPENSE","categoryId":%d}]}""".formatted(rowId(otherUpload, 2), secret))
                .andExpect(status().isOk());
        other.post("/api/bank-imports/" + otherImport + "/commit", "").andExpect(status().isOk());

        long importId = id(upload(user, revolut, REVOLUT));
        suggest(user, importId).andExpect(status().isOk());

        assertThat(jev.requests).isNotEmpty();
        JsonMapper json = JsonMapper.builder().build();
        for (JevRequest request : jev.requests) {
            assertThat(json.writeValueAsString(request))
                    .doesNotContain("Categoria Segreta Di B")
                    .doesNotContain("suggerimento segreto")
                    .doesNotContain("Nota privata di B")
                    .doesNotContain("Negozio Privato Di B");
        }
    }

    @Test
    void cardRowsTellJevTheMerchantType() throws Exception {
        long broker = id(user.post("/api/accounts", """
                        {"name":"Broker","type":"BROKER","currency":"EUR"}""").andExpect(status().isCreated()));
        String file;
        try (var in = getClass().getResourceAsStream("/statements/trade-republic.csv")) {
            file = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        long importId = id(user.postCsv("/api/bank-imports?accountId=" + broker, file)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.format").value("TRADE_REPUBLIC")));

        suggest(user, importId).andExpect(status().isOk());

        Map<String, Map<String, Object>> byDescription = new HashMap<>();
        jev.requests.forEach(r -> byDescription.put(FakeJev.description(r), FakeJev.transaction(r)));
        assertThat(byDescription.get("CORNER MARKET"))
                .containsEntry("merchant_type", "Grocery stores, supermarkets")
                .doesNotContainKey("counterparty");
        assertThat(byDescription.get("BISTRO LUME MILANO")).containsEntry("merchant_type", "Restaurants");
        assertThat(byDescription.values())
                .filteredOn(t -> ((String) t.get("description")).startsWith("Interest payment"))
                .singleElement()
                .satisfies(t -> assertThat(t).doesNotContainKey("merchant_type"));
    }
}
