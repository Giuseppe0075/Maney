package com.giuseppesica.maney.planning;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Recurring templates and occurrences through the API, with today fixed at 2026-12-11 (see PlanningTestClock). */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, PlanningTestClock.class})
class RecurringIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private Api api;
    private Api.User user;
    private long conto;
    private long risparmi;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc);
        user = api.newUser();
        conto = account(user, "Conto");
        risparmi = account(user, "Risparmi");
    }

    private static long account(Api.User owner, String name) throws Exception {
        return id(owner.post("/api/accounts", """
                        {"name":"%s","type":"CHECKING","currency":"EUR"}""".formatted(name)).andExpect(status().isCreated()));
    }

    private long categoryId(String name) throws Exception {
        List<Number> ids = read(user.get("/api/categories"), "$[?(@.name == '" + name + "')].id");
        return ids.getFirst().longValue();
    }

    private ResultActions createTemplate(Api.User owner, String json) throws Exception {
        return owner.post("/api/recurring", json);
    }

    /** A monthly expense from {@code conto}. */
    private long monthlyExpense(String name, int day, String startOn, boolean autoPost) throws Exception {
        return id(createTemplate(user, """
                        {"name":"%s","kind":"EXPENSE","amount":50,"accountId":%d,"schedule":"MONTHLY",
                         "dayOfMonth":%d,"startOn":"%s","autoPost":%s}""".formatted(name, conto, day, startOn, autoPost))
                .andExpect(status().isCreated()));
    }

    private List<Object> transactions(Api.User owner) throws Exception {
        return read(owner.get("/api/transactions?size=200"), "$.items");
    }

    private LocalDate pausedOn(long templateId) {
        return jdbc.queryForObject(
                "select paused_on from recurring_template where id = ?", LocalDate.class, templateId);
    }

    private String confirmPath(long templateId, String date) {
        return "/api/recurring/due/" + templateId + "/" + date + "/confirm";
    }

    private String skipPath(long templateId, String date) {
        return "/api/recurring/due/" + templateId + "/" + date + "/skip";
    }

    @Test
    void deletingAllDataRemovesTemplatesBudgetsAndTargets() throws Exception {
        monthlyExpense(
                "Affitto", 1, LocalDate.now().minusMonths(2).withDayOfMonth(1).toString(), true);
        user.get("/api/recurring/due").andExpect(status().isOk());
        user.post("/api/budgets", """
                        {"categoryId":%d,"amount":400,"fromMonth":"2026-01"}""".formatted(categoryId("Spesa"))).andExpect(status().isCreated());
        user.put("/api/allocation/targets", """
                        {"targets":[{"key":"EQUITY","targetPct":100}],"liquidityTarget":5000}""").andExpect(status().isOk());

        user.post("/api/user/me/delete-data", """
                        {"confirm":"DELETE"}""").andExpect(status().isNoContent());

        user.get("/api/recurring").andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/recurring/due").andExpect(jsonPath("$.due", hasSize(0)));
        user.get("/api/budgets").andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/allocation/targets")
                .andExpect(jsonPath("$.targets", hasSize(0)))
                .andExpect(jsonPath("$.liquidityTarget").value(nullValue()));
        assertThat(transactions(user)).isEmpty();
    }

    @Test
    void templateCrud() throws Exception {
        long spesa = categoryId("Abbonamenti");
        long templateId = id(createTemplate(user, """
                        {"name":" Palestra ","kind":"EXPENSE","amount":39.9,"accountId":%d,"categoryId":%d,
                         "note":"mensile","tags":["sport","Casa"],"schedule":"MONTHLY","dayOfMonth":31,
                         "month":7,"startOn":"2026-12-01"}""".formatted(conto, spesa))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Palestra"))
                .andExpect(jsonPath("$.amount").value(39.90))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.categoryId").value(spesa))
                .andExpect(jsonPath("$.tags", contains("Casa", "sport")))
                .andExpect(jsonPath("$.month").value(nullValue())) // not used by MONTHLY
                .andExpect(jsonPath("$.nextDueOn").value("2026-12-31"))
                .andExpect(jsonPath("$.autoPost").value(false))
                .andExpect(jsonPath("$.active").value(true)));

        user.get("/api/recurring/" + templateId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dayOfMonth").value(31));

        long stipendio = id(createTemplate(user, """
                        {"name":"Stipendio","kind":"INCOME","amount":2000,"accountId":%d,"schedule":"MONTHLY",
                         "dayOfMonth":27,"startOn":"2026-12-01"}""".formatted(conto))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.nextDueOn").value("2026-12-27")));
        user.get("/api/recurring")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", contains((int) stipendio, (int) templateId)));

        // Weekly transfer, then back to a quarterly expense.
        user.put("/api/recurring/" + templateId, """
                        {"name":"Risparmio","kind":"TRANSFER","amount":100,"accountId":%d,"toAccountId":%d,
                         "schedule":"WEEKLY","dayOfWeek":"MONDAY","startOn":"2026-12-01","autoPost":true}""".formatted(conto, risparmi))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("TRANSFER"))
                .andExpect(jsonPath("$.toAccountId").value(risparmi))
                .andExpect(jsonPath("$.dayOfMonth").value(nullValue()))
                .andExpect(jsonPath("$.dayOfWeek").value("MONDAY"))
                .andExpect(jsonPath("$.tags", empty()))
                .andExpect(jsonPath("$.autoPost").value(true))
                // The next unhandled occurrence was Dec 31: the new schedule applies from there.
                .andExpect(jsonPath("$.nextDueOn").value("2027-01-04"));

        user.delete("/api/recurring/" + templateId).andExpect(status().isNoContent());
        user.get("/api/recurring/" + templateId).andExpect(status().isNotFound());
        user.get("/api/recurring").andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void templateValidation() throws Exception {
        String base = """
                {"name":"X","kind":"%s","amount":%s,"accountId":%d,%s"schedule":"%s",%s"startOn":"2026-12-01"%s}""";
        // Bean validation: missing amount, day 32.
        createTemplate(user, """
                        {"name":"X","kind":"EXPENSE","accountId":%d,"schedule":"MONTHLY","dayOfMonth":1,
                         "startOn":"2026-12-01"}""".formatted(conto))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.amount").exists());
        createTemplate(user, base.formatted("EXPENSE", "10", conto, "", "MONTHLY", "\"dayOfMonth\":32,", ""))
                .andExpect(status().isBadRequest());
        // Schedule fields missing for the type.
        createTemplate(user, base.formatted("EXPENSE", "10", conto, "", "MONTHLY", "", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SCHEDULE_INCOMPLETE"));
        createTemplate(user, base.formatted("EXPENSE", "10", conto, "", "WEEKLY", "\"dayOfMonth\":3,", ""))
                .andExpect(status().isBadRequest());
        createTemplate(user, base.formatted("EXPENSE", "10", conto, "", "YEARLY", "\"month\":2,\"dayOfMonth\":30,", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SCHEDULE_INVALID_DAY"));
        createTemplate(user, base.formatted("EXPENSE", "10", conto, "", "EVERY_N_MONTHS", "\"dayOfMonth\":3,", ""))
                .andExpect(status().isBadRequest());
        // Kinds and accounts.
        createTemplate(user, base.formatted("ADJUSTMENT", "10", conto, "", "MONTHLY", "\"dayOfMonth\":3,", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RECURRING_KIND"));
        createTemplate(
                        user,
                        base.formatted(
                                "EXPENSE",
                                "10",
                                conto,
                                "\"toAccountId\":" + risparmi + ",",
                                "MONTHLY",
                                "\"dayOfMonth\":3,",
                                ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RECURRING_TO_ACCOUNT"));
        createTemplate(user, base.formatted("TRANSFER", "10", conto, "", "MONTHLY", "\"dayOfMonth\":3,", ""))
                .andExpect(status().isBadRequest());
        createTemplate(
                        user,
                        base.formatted(
                                "TRANSFER",
                                "10",
                                conto,
                                "\"toAccountId\":" + conto + ",",
                                "MONTHLY",
                                "\"dayOfMonth\":3,",
                                ""))
                .andExpect(status().isBadRequest());
        createTemplate(
                        user,
                        base.formatted(
                                "EXPENSE",
                                "10",
                                conto,
                                "",
                                "MONTHLY",
                                "\"dayOfMonth\":3,",
                                ",\"endOn\":\"2026-11-30\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RECURRING_END_BEFORE_START"));
        // Another user's account is not found.
        Api.User other = api.newUser();
        long othersAccount = account(other, "Altro");
        createTemplate(user, base.formatted("EXPENSE", "10", othersAccount, "", "MONTHLY", "\"dayOfMonth\":3,", ""))
                .andExpect(status().isNotFound());
        user.get("/api/recurring").andExpect(jsonPath("$", empty()));
    }

    @Test
    void dueCatchesUpOverMissedMonthsOldestFirst() throws Exception {
        long rent = monthlyExpense("Affitto", 31, "2026-08-01", false);
        long weekly = id(createTemplate(user, """
                        {"name":"Spesa","kind":"EXPENSE","amount":20,"accountId":%d,"schedule":"WEEKLY",
                         "dayOfWeek":"FRIDAY","startOn":"2026-11-25","endOn":"2026-12-05"}""".formatted(conto)).andExpect(status().isCreated()));

        user.get("/api/recurring/due")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-12-11"))
                .andExpect(jsonPath("$.autoPosted", empty()))
                .andExpect(jsonPath(
                        "$.due[*].dueOn",
                        contains("2026-08-31", "2026-09-30", "2026-10-31", "2026-11-27", "2026-11-30", "2026-12-04")))
                .andExpect(jsonPath(
                        "$.due[*].templateId",
                        contains((int) rent, (int) rent, (int) rent, (int) weekly, (int) rent, (int) weekly)))
                .andExpect(jsonPath("$.due[0].amount").value(50.00))
                .andExpect(jsonPath("$.due[0].accountId").value(conto));
        // Listing creates nothing.
        assertThat(transactions(user)).isEmpty();
    }

    @Test
    void confirmAndSkipAreIdempotent() throws Exception {
        long rent = monthlyExpense("Affitto", 31, "2026-08-01", false);

        // Out of order, with overrides: the import key keeps the due date, the transaction takes the new date.
        long transactionId = ((Number) read(
                        user.post(confirmPath(rent, "2026-09-30"), """
                                        {"amount":55.5,"date":"2026-10-02","accountId":%d,"note":"pagato tardi"}""".formatted(risparmi))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                                .andExpect(jsonPath("$.dueOn").value("2026-09-30"))
                                // Aug 31 is still waiting.
                                .andExpect(jsonPath("$.nextDueOn").value("2026-08-31")),
                        "$.transactionId"))
                .longValue();
        user.get("/api/transactions/" + transactionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-10-02"))
                .andExpect(jsonPath("$.kind").value("EXPENSE"))
                .andExpect(jsonPath("$.amount").value(55.50))
                .andExpect(jsonPath("$.fromAccountId").value(risparmi))
                .andExpect(jsonPath("$.note").value("pagato tardi"))
                .andExpect(jsonPath("$.counted").value(true))
                // Created from a template, not imported from a file.
                .andExpect(jsonPath("$.recurring").value(true))
                .andExpect(jsonPath("$.imported").value(false));

        // Confirming again returns the same transaction and creates nothing.
        user.post(confirmPath(rent, "2026-09-30"), "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionId").value(transactionId));
        assertThat(transactions(user)).hasSize(1);

        user.get("/api/recurring/due")
                .andExpect(jsonPath("$.due[*].dueOn", contains("2026-08-31", "2026-10-31", "2026-11-30")));

        user.post(skipPath(rent, "2026-08-31"), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SKIPPED"))
                .andExpect(jsonPath("$.transactionId").value(nullValue()))
                // Aug skipped and Sep confirmed: Oct is next.
                .andExpect(jsonPath("$.nextDueOn").value("2026-10-31"));
        user.post(skipPath(rent, "2026-08-31"), "").andExpect(status().isOk());
        user.post(confirmPath(rent, "2026-08-31"), "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OCCURRENCE_SKIPPED"));
        user.post(skipPath(rent, "2026-09-30"), "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OCCURRENCE_RECORDED"));

        // Without a body the template's values apply.
        user.post(confirmPath(rent, "2026-10-31"), "").andExpect(status().isOk());
        user.get("/api/recurring/due").andExpect(jsonPath("$.due[*].dueOn", contains("2026-11-30")));
        user.get("/api/recurring/" + rent).andExpect(jsonPath("$.nextDueOn").value("2026-11-30"));
        List<Number> amounts = read(user.get("/api/transactions?size=200"), "$.items[*].amount");
        assertThat(amounts).extracting(Number::doubleValue).containsExactlyInAnyOrder(55.5, 50.0);

        // Not an occurrence of the template, or before its start: 404.
        user.post(confirmPath(rent, "2026-09-15"), "").andExpect(status().isNotFound());
        user.post(skipPath(rent, "2026-07-31"), "").andExpect(status().isNotFound());

        // An override that breaks the transaction rules (a transfer into its own source account) is a 400 from the
        // ledger check and records nothing: no transaction, no occurrence row, the next due date unchanged.
        long transfer = id(createTemplate(user, """
                        {"name":"Risparmio","kind":"TRANSFER","amount":100,"accountId":%d,"toAccountId":%d,
                         "schedule":"MONTHLY","dayOfMonth":1,"startOn":"2026-12-01"}""".formatted(conto, risparmi)).andExpect(status().isCreated()));
        int before = transactions(user).size();
        user.post(confirmPath(transfer, "2026-12-01"), """
                        {"accountId":%d}""".formatted(risparmi)).andExpect(status().isBadRequest());
        assertThat(transactions(user)).hasSize(before);
        assertThat(jdbc.queryForObject(
                        "select count(*) from recurring_occurrence where template_id = ?", Integer.class, transfer))
                .isZero();
        user.get("/api/recurring/" + transfer).andExpect(jsonPath("$.nextDueOn").value("2026-12-01"));
        user.get("/api/recurring/due")
                .andExpect(jsonPath("$.due[?(@.templateId == " + transfer + ")].dueOn", contains("2026-12-01")));
    }

    @Test
    void confirmedTransactionCarriesTheTemplatesCategoryAndTags() throws Exception {
        long abbonamenti = categoryId("Abbonamenti");
        long templateId =
                id(createTemplate(user, """
                        {"name":"Netflix","kind":"EXPENSE","amount":12.99,"accountId":%d,"categoryId":%d,
                         "tags":["streaming"],"note":"Netflix","schedule":"MONTHLY","dayOfMonth":3,
                         "startOn":"2026-12-01"}""".formatted(conto, abbonamenti)).andExpect(status().isCreated()));
        long transactionId =
                ((Number) read(user.post(confirmPath(templateId, "2026-12-03"), ""), "$.transactionId")).longValue();
        user.get("/api/transactions/" + transactionId)
                .andExpect(jsonPath("$.date").value("2026-12-03"))
                .andExpect(jsonPath("$.categoryId").value(abbonamenti))
                .andExpect(jsonPath("$.tags", contains("streaming")))
                .andExpect(jsonPath("$.note").value("Netflix"));
        // Deleting the template keeps its transactions.
        user.delete("/api/recurring/" + templateId).andExpect(status().isNoContent());
        user.get("/api/transactions/" + transactionId).andExpect(status().isOk());
    }

    @Test
    void autoPostOnFirstDueCallAndNotRecreatedAfterDelete() throws Exception {
        long templateId = monthlyExpense("Mutuo", 1, "2026-10-01", true);

        ResultActions first = user.get("/api/recurring/due")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.due", empty()))
                .andExpect(jsonPath("$.autoPosted[*].dueOn", contains("2026-10-01", "2026-11-01", "2026-12-01")))
                .andExpect(jsonPath("$.autoPosted[0].templateId").value(templateId))
                .andExpect(jsonPath("$.autoPosted[0].amount").value(50.00));
        List<Number> ids = read(first, "$.autoPosted[*].transactionId");
        assertThat(transactions(user)).hasSize(3);
        user.get("/api/transactions/" + ids.get(1).longValue())
                .andExpect(jsonPath("$.date").value("2026-11-01"))
                .andExpect(jsonPath("$.fromAccountId").value(conto));
        user.get("/api/accounts/" + conto).andExpect(jsonPath("$.balance").value(-150.0));
        user.get("/api/recurring/" + templateId)
                .andExpect(jsonPath("$.nextDueOn").value("2027-01-01"));

        // Opening the app again posts nothing new.
        user.get("/api/recurring/due").andExpect(jsonPath("$.autoPosted", empty()));

        // Undo: the user deletes November's transaction. It is not posted again, nor proposed.
        user.delete("/api/transactions/" + ids.get(1).longValue()).andExpect(status().isNoContent());
        user.get("/api/recurring/due")
                .andExpect(jsonPath("$.autoPosted", empty()))
                .andExpect(jsonPath("$.due", empty()));
        assertThat(transactions(user)).hasSize(2);
        // Confirming the undone occurrence returns its (now empty) record instead of posting it again.
        user.post(confirmPath(templateId, "2026-11-01"), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTO_POSTED"))
                .andExpect(jsonPath("$.transactionId").value(nullValue()));
        assertThat(transactions(user)).hasSize(2);
    }

    @Test
    void pausedTemplatesAreNotDueAndReactivationDropsOnlyWhatFellWhilePaused() throws Exception {
        long templateId = monthlyExpense("Abbonamento", 5, "2026-09-01", true);
        String paused = """
                {"name":"Abbonamento","kind":"EXPENSE","amount":50,"accountId":%d,"schedule":"MONTHLY",
                 "dayOfMonth":5,"startOn":"2026-09-01","active":%s}""";
        user.put("/api/recurring/" + templateId, paused.formatted(conto, false)).andExpect(status().isOk());
        user.get("/api/recurring/due")
                .andExpect(jsonPath("$.autoPosted", empty()))
                .andExpect(jsonPath("$.due", empty()));
        user.post(confirmPath(templateId, "2026-09-05"), "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RECURRING_PAUSED"));

        // The clock is fixed: pretend the pause started on Oct 10. Sep 5 and Oct 5 were already due then and stay due;
        // Nov 5 and Dec 5 fell while paused and are dropped.
        assertThat(pausedOn(templateId)).isEqualTo(LocalDate.parse("2026-12-11"));
        jdbc.update(
                "update recurring_template set paused_on = ? where id = ?", LocalDate.parse("2026-10-10"), templateId);
        // Not auto-posted on reactivation itself: the next due call does it.
        user.put("/api/recurring/" + templateId, paused.formatted(conto, true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoPost").value(true))
                .andExpect(jsonPath("$.nextDueOn").value("2026-09-05"));
        assertThat(pausedOn(templateId)).isNull();
        user.post(confirmPath(templateId, "2026-11-05"), "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OCCURRENCE_PAUSED"));
        user.post(skipPath(templateId, "2026-12-05"), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAUSED"));
        user.get("/api/recurring/due")
                .andExpect(jsonPath("$.autoPosted[*].dueOn", contains("2026-09-05", "2026-10-05")))
                .andExpect(jsonPath("$.due", empty()));
        user.get("/api/recurring/" + templateId)
                .andExpect(jsonPath("$.nextDueOn").value("2027-01-05"));
        assertThat(transactions(user)).hasSize(2);
    }

    @Test
    void pausingAndResumingTheSameDayKeepsEverythingDue() throws Exception {
        long templateId = monthlyExpense("Palestra", 5, "2026-10-01", false);
        String body = """
                {"name":"Palestra","kind":"EXPENSE","amount":50,"accountId":%d,"schedule":"MONTHLY",
                 "dayOfMonth":5,"startOn":"2026-10-01","active":%s}""";
        user.put("/api/recurring/" + templateId, body.formatted(conto, false)).andExpect(status().isOk());
        user.put("/api/recurring/" + templateId, body.formatted(conto, true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextDueOn").value("2026-10-05"));
        user.get("/api/recurring/due")
                .andExpect(jsonPath("$.due[*].dueOn", contains("2026-10-05", "2026-11-05", "2026-12-05")));
    }

    @Test
    void simultaneousDueCallsPostEachOccurrenceOnce() throws Exception {
        monthlyExpense("Bolletta", 15, "2026-06-01", true);
        int callers = 6;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                Callable<Integer> call = () -> {
                    start.await();
                    ResultActions due = user.get("/api/recurring/due").andExpect(status().isOk());
                    List<Object> posted = read(due, "$.autoPosted");
                    return posted.size();
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            int posted = 0;
            for (Future<Integer> result : results) {
                posted += result.get();
            }
            // Jun 15 … Nov 15: six occurrences, posted once in total.
            assertThat(posted).isEqualTo(6);
        } finally {
            pool.shutdownNow();
        }
        assertThat(transactions(user)).hasSize(6);
    }

    @Test
    void otherUsersTemplatesAreNotFound() throws Exception {
        long templateId = monthlyExpense("Affitto", 1, "2026-11-01", false);
        Api.User other = api.newUser();
        long otherAccount = account(other, "Suo");
        other.get("/api/recurring/" + templateId).andExpect(status().isNotFound());
        other.put("/api/recurring/" + templateId, """
                        {"name":"X","kind":"EXPENSE","amount":1,"accountId":%d,"schedule":"MONTHLY","dayOfMonth":1,
                         "startOn":"2026-11-01"}""".formatted(otherAccount)).andExpect(status().isNotFound());
        other.delete("/api/recurring/" + templateId).andExpect(status().isNotFound());
        other.post(confirmPath(templateId, "2026-11-01"), "").andExpect(status().isNotFound());
        other.post(skipPath(templateId, "2026-11-01"), "").andExpect(status().isNotFound());
        other.get("/api/recurring").andExpect(jsonPath("$", empty()));
        other.get("/api/recurring/due").andExpect(jsonPath("$.due", empty()));
        // The owner still has both occurrences waiting.
        user.get("/api/recurring/due").andExpect(jsonPath("$.due", hasSize(2)));
    }

    @Test
    void unauthenticatedIs401() throws Exception {
        mvc.perform(get("/api/recurring")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/recurring/due")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/budgets/progress")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/allocation")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/allocation/targets")).andExpect(status().isUnauthorized());
    }
}
