package com.giuseppesica.maney.planning;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Budgets through the API, with today fixed at 2026-12-11 (11 of 31 days elapsed; see PlanningTestClock). */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, PlanningTestClock.class})
class BudgetIntegrationTest {

    @Autowired
    private MockMvc mvc;

    private Api api;
    private Api.User user;
    private long conto;
    private long spesa;
    private long supermercato;
    private long auto;
    private long sport;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc);
        user = api.newUser();
        conto = id(user.post("/api/accounts", """
                        {"name":"Conto","type":"CHECKING","currency":"EUR"}""").andExpect(status().isCreated()));
        spesa = categoryId("Spesa");
        auto = categoryId("Auto");
        sport = categoryId("Sport");
        supermercato = id(user.post("/api/categories", """
                        {"name":"Supermercato","parentId":%d}""".formatted(spesa)).andExpect(status().isCreated()));
    }

    private long categoryId(String name) throws Exception {
        List<Number> ids = read(user.get("/api/categories"), "$[?(@.name == '" + name + "')].id");
        return ids.getFirst().longValue();
    }

    private void movement(String kind, String amount, String date, long categoryId, String extra) throws Exception {
        String account = kind.equals("INCOME") ? "toAccountId" : "fromAccountId";
        user.post("/api/transactions", """
                        {"date":"%s","kind":"%s","amount":%s,"%s":%d,"categoryId":%d%s}""".formatted(date, kind, amount, account, conto, categoryId, extra))
                .andExpect(status().isCreated());
    }

    private void expense(String amount, String date, long categoryId) throws Exception {
        movement("EXPENSE", amount, date, categoryId, "");
    }

    /** November and December 2026 (see each figure in the tests). */
    private void seedMovements() throws Exception {
        expense("120", "2026-11-10", spesa);
        expense("80", "2026-11-20", auto);
        expense("100", "2026-12-03", spesa);
        expense("50.25", "2026-12-05", supermercato);
        movement("INCOME", "10", "2026-12-06", spesa, ""); // a refund: income, it doesn't lower what was spent
        movement("EXPENSE", "1000", "2026-12-04", spesa, ",\"counted\":false"); // not counted: not spent
        expense("30", "2026-12-02", auto);
        expense("25", "2026-12-08", sport);
        long risparmi = id(user.post("/api/accounts", """
                        {"name":"Risparmi","type":"SAVINGS","currency":"EUR"}""").andExpect(status().isCreated()));
        user.post("/api/transactions", """
                        {"date":"2026-12-01","kind":"TRANSFER","amount":500,"fromAccountId":%d,"toAccountId":%d}""".formatted(conto, risparmi)).andExpect(status().isCreated());
    }

    private ResultActions createBudget(
            Api.User owner, Long categoryId, String amount, String from, String to, Boolean rollover) throws Exception {
        return owner.post("/api/budgets", """
                {"categoryId":%s,"amount":%s,"fromMonth":"%s","toMonth":%s,"rollover":%s}""".formatted(
                        categoryId, amount, from, to == null ? "null" : "\"" + to + "\"", rollover));
    }

    private static BigDecimal number(ResultActions result, String path) throws Exception {
        List<Number> values = read(result, path);
        assertThat(values).as(path).hasSize(1);
        return new BigDecimal(values.getFirst().toString());
    }

    @Test
    void progressMatchesTheCashFlowReport() throws Exception {
        seedMovements();
        createBudget(user, spesa, "300", "2026-11", null, null).andExpect(status().isCreated());
        createBudget(user, null, "1000", "2026-01", null, null).andExpect(status().isCreated());

        ResultActions progress = user.get("/api/budgets/progress?month=2026-12")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month").value("2026-12"))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.daysInMonth").value(31))
                .andExpect(jsonPath("$.elapsedDays").value(11))
                .andExpect(jsonPath("$.budgets", hasSize(2)))
                .andExpect(jsonPath("$.budgets[0].categoryId").value(nullValue()))
                .andExpect(jsonPath("$.budgets[1].categoryId").value(spesa));
        ResultActions cashFlow =
                user.get("/api/reports/cash-flow?from=2026-12&to=2026-12").andExpect(status().isOk());

        // Spesa: 100 + 50.25 (subcategory) ; the refund, the uncounted 1000 and the transfer are left out.
        BigDecimal spesaSpent = number(progress, "$.budgets[?(@.categoryId == " + spesa + ")].spent");
        BigDecimal spesaCell =
                number(cashFlow, "$.categories[?(@.kind == 'EXPENSE' && @.categoryId == " + spesa + ")].amounts[0]");
        assertThat(spesaSpent).isEqualByComparingTo("150.25").isEqualByComparingTo(spesaCell.negate());
        // Total: Spesa 150.25 + Auto 30 + Sport 25 = the month's expense.
        BigDecimal totalSpent = number(progress, "$.budgets[?(@.categoryId == null)].spent");
        List<Number> expense = read(cashFlow, "$.totals.expense");
        assertThat(totalSpent)
                .isEqualByComparingTo("205.25")
                .isEqualByComparingTo(new BigDecimal(expense.getFirst().toString()).negate());

        progress.andExpect(jsonPath("$.budgets[1].name").value("Spesa"))
                .andExpect(jsonPath("$.budgets[1].budget").value(300.00))
                .andExpect(jsonPath("$.budgets[1].carriedOver").value(0.00))
                .andExpect(jsonPath("$.budgets[1].remaining").value(149.75))
                .andExpect(jsonPath("$.budgets[1].pct").value(0.5008))
                // 150.25 / 11 × 31 = 423.43 > 300: on track to go over.
                .andExpect(jsonPath("$.budgets[1].projected").value(423.43))
                .andExpect(jsonPath("$.budgets[1].status").value("WARNING"))
                .andExpect(jsonPath("$.budgets[0].name").value(nullValue()))
                .andExpect(jsonPath("$.budgets[0].pct").value(0.2052))
                .andExpect(jsonPath("$.budgets[0].projected").value(578.43))
                .andExpect(jsonPath("$.budgets[0].status").value("OK"));

        // A past month: everything elapsed, the projection is what was spent.
        user.get("/api/budgets/progress?month=2026-11")
                .andExpect(jsonPath("$.elapsedDays").value(30))
                .andExpect(jsonPath("$.budgets[1].spent").value(120.00))
                .andExpect(jsonPath("$.budgets[1].projected").value(120.00))
                .andExpect(jsonPath("$.budgets[1].status").value("OK"))
                .andExpect(jsonPath("$.budgets[0].spent").value(200.00));
        // Before the Spesa budget starts only the total one is active.
        user.get("/api/budgets/progress?month=2026-10").andExpect(jsonPath("$.budgets", hasSize(1)));
    }

    @Test
    void rolloverCarriesLastMonthsRemainder() throws Exception {
        seedMovements();
        // Auto, 50 a month from October: Oct spends 0 (carries 50), Nov spends 80 of 100 (carries 20).
        createBudget(user, auto, "50", "2026-10", null, true).andExpect(status().isCreated());

        user.get("/api/budgets/progress?month=2026-11")
                .andExpect(jsonPath("$.budgets[0].carriedOver").value(50.00))
                .andExpect(jsonPath("$.budgets[0].budget").value(100.00))
                .andExpect(jsonPath("$.budgets[0].spent").value(80.00))
                .andExpect(jsonPath("$.budgets[0].pct").value(0.8))
                .andExpect(jsonPath("$.budgets[0].status").value("WARNING"));
        user.get("/api/budgets/progress?month=2026-12")
                .andExpect(jsonPath("$.budgets[0].amount").value(50.00))
                .andExpect(jsonPath("$.budgets[0].carriedOver").value(20.00))
                .andExpect(jsonPath("$.budgets[0].budget").value(70.00))
                .andExpect(jsonPath("$.budgets[0].spent").value(30.00))
                .andExpect(jsonPath("$.budgets[0].remaining").value(40.00))
                .andExpect(jsonPath("$.budgets[0].pct").value(0.4286))
                .andExpect(jsonPath("$.budgets[0].projected").value(84.55))
                .andExpect(jsonPath("$.budgets[0].status").value("WARNING"));

        // Overspending carries a negative amount. December is not over: it passes on its projection,
        // 70 − 130 / 11 × 31 (366.36) = −296.36.
        expense("100", "2026-12-09", auto);
        user.get("/api/budgets/progress?month=2027-01")
                .andExpect(jsonPath("$.elapsedDays").value(0))
                .andExpect(jsonPath("$.budgets[0].carriedOver").value(-296.36))
                .andExpect(jsonPath("$.budgets[0].budget").value(-246.36))
                .andExpect(jsonPath("$.budgets[0].pct").value(nullValue()))
                .andExpect(jsonPath("$.budgets[0].status").value("OVER"));
    }

    @Test
    void rolloverIntoAFutureMonthUsesTheCurrentMonthsProjection() throws Exception {
        seedMovements();
        // Spesa, 300 a month from November: November spends 120 (carries 180), so December has 480.
        createBudget(user, spesa, "300", "2026-11", null, true).andExpect(status().isCreated());
        user.get("/api/budgets/progress?month=2026-12")
                .andExpect(jsonPath("$.budgets[0].carriedOver").value(180.00))
                .andExpect(jsonPath("$.budgets[0].budget").value(480.00))
                .andExpect(jsonPath("$.budgets[0].spent").value(150.25))
                .andExpect(jsonPath("$.budgets[0].projected").value(423.43));

        // January: December carries 480 − its projection 423.43, not 480 − the 150.25 spent so far.
        user.get("/api/budgets/progress?month=2027-01")
                .andExpect(jsonPath("$.budgets[0].carriedOver").value(56.57))
                .andExpect(jsonPath("$.budgets[0].budget").value(356.57));

        // February: January is not over either, so it passes the carry on unchanged, even with a movement dated in it.
        expense("40", "2027-01-15", spesa);
        user.get("/api/budgets/progress?month=2027-01")
                .andExpect(jsonPath("$.budgets[0].spent").value(40.00))
                .andExpect(jsonPath("$.budgets[0].carriedOver").value(56.57));
        user.get("/api/budgets/progress?month=2027-02")
                .andExpect(jsonPath("$.budgets[0].carriedOver").value(56.57))
                .andExpect(jsonPath("$.budgets[0].budget").value(356.57));

        // A budget that starts after the current month has nothing to carry yet.
        createBudget(user, sport, "60", "2027-01", null, true).andExpect(status().isCreated());
        user.get("/api/budgets/progress?month=2027-03")
                .andExpect(jsonPath("$.budgets[?(@.name == 'Sport')].carriedOver", contains(0.0)));
    }

    @Test
    void overWhenMoreIsSpentThanBudgeted() throws Exception {
        seedMovements();
        createBudget(user, sport, "20", "2026-12", "2026-12", false).andExpect(status().isCreated());
        user.get("/api/budgets/progress?month=2026-12")
                .andExpect(jsonPath("$.budgets[0].name").value("Sport"))
                .andExpect(jsonPath("$.budgets[0].spent").value(25.00))
                .andExpect(jsonPath("$.budgets[0].remaining").value(-5.00))
                .andExpect(jsonPath("$.budgets[0].pct").value(1.25))
                .andExpect(jsonPath("$.budgets[0].status").value("OVER"));
        // Past its last month.
        user.get("/api/budgets/progress?month=2027-01").andExpect(jsonPath("$.budgets", empty()));
        // A category without movements has spent 0.
        createBudget(user, categoryId("Viaggi"), "200", "2026-12", null, false).andExpect(status().isCreated());
        user.get("/api/budgets/progress")
                .andExpect(jsonPath("$.month").value("2026-12"))
                .andExpect(jsonPath("$.budgets[?(@.name == 'Viaggi')].spent", contains(0.0)))
                .andExpect(jsonPath("$.budgets[?(@.name == 'Viaggi')].status", contains("OK")));
    }

    @Test
    void budgetCrud() throws Exception {
        long budgetId = id(createBudget(user, spesa, "300.5", "2026-01", "2026-12", true)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.categoryId").value(spesa))
                .andExpect(jsonPath("$.categoryName").value("Spesa"))
                .andExpect(jsonPath("$.amount").value(300.50))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.fromMonth").value("2026-01"))
                .andExpect(jsonPath("$.toMonth").value("2026-12"))
                .andExpect(jsonPath("$.rollover").value(true)));
        long total = id(createBudget(user, null, "1500", "2026-01", null, null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.categoryId").value(nullValue()))
                .andExpect(jsonPath("$.rollover").value(false)));
        // The same category again, after the first one ends, is fine.
        createBudget(user, spesa, "350", "2027-01", null, null).andExpect(status().isCreated());

        user.get("/api/budgets")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].amount", contains(1500.00, 300.50, 350.00)));
        user.put("/api/budgets/" + budgetId, """
                        {"categoryId":%d,"amount":320,"fromMonth":"2026-02","toMonth":"2026-12"}""".formatted(spesa))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(320.00))
                .andExpect(jsonPath("$.fromMonth").value("2026-02"))
                .andExpect(jsonPath("$.rollover").value(true)); // null keeps it
        user.get("/api/budgets/" + budgetId).andExpect(jsonPath("$.amount").value(320.00));
        user.delete("/api/budgets/" + total).andExpect(status().isNoContent());
        user.get("/api/budgets/" + total).andExpect(status().isNotFound());
        user.get("/api/budgets").andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void budgetValidation() throws Exception {
        createBudget(user, spesa, "300", "2026-01", null, null).andExpect(status().isCreated());
        // Overlapping months for the same category: 409.
        createBudget(user, spesa, "100", "2026-06", "2026-08", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BUDGET_OVERLAP"));
        createBudget(user, null, "100", "2026-06", null, null).andExpect(status().isCreated());
        createBudget(user, null, "100", "2025-06", "2026-06", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BUDGET_OVERLAP"));
        // A subcategory: 400. Another user's category: 404.
        createBudget(user, supermercato, "100", "2026-01", null, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BUDGET_SUBCATEGORY"));
        Api.User other = api.newUser();
        List<Number> othersSpesa = read(other.get("/api/categories"), "$[?(@.name == 'Spesa')].id");
        createBudget(user, othersSpesa.getFirst().longValue(), "100", "2026-01", null, null)
                .andExpect(status().isNotFound());
        // Bad amounts and months: 400.
        createBudget(user, auto, "0", "2026-01", null, null).andExpect(status().isBadRequest());
        createBudget(user, auto, "10.001", "2026-01", null, null).andExpect(status().isBadRequest());
        createBudget(user, auto, "10", "2026-13", null, null).andExpect(status().isBadRequest());
        createBudget(user, auto, "10", "26-01", null, null).andExpect(status().isBadRequest());
        createBudget(user, auto, "10", "2026-05", "2026-04", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BUDGET_MONTHS"));
        user.post("/api/budgets", """
                        {"categoryId":%d,"amount":10}""".formatted(auto))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.fromMonth").exists());
        user.get("/api/budgets/progress?month=2026-13")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_MONTH"));
        user.get("/api/budgets").andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void otherUsersBudgetsAreNotFound() throws Exception {
        seedMovements();
        long budgetId =
                id(createBudget(user, spesa, "300", "2026-01", null, null).andExpect(status().isCreated()));
        Api.User other = api.newUser();
        other.get("/api/budgets/" + budgetId).andExpect(status().isNotFound());
        other.put("/api/budgets/" + budgetId, """
                        {"amount":1,"fromMonth":"2026-01"}""").andExpect(status().isNotFound());
        other.delete("/api/budgets/" + budgetId).andExpect(status().isNotFound());
        other.get("/api/budgets").andExpect(jsonPath("$", empty()));
        // The other user's total budget sees only their own (no) expenses.
        createBudget(other, null, "100", "2026-12", null, null).andExpect(status().isCreated());
        other.get("/api/budgets/progress?month=2026-12")
                .andExpect(jsonPath("$.budgets", hasSize(1)))
                .andExpect(jsonPath("$.budgets[0].spent").value(0.00));
        user.get("/api/budgets/" + budgetId).andExpect(status().isOk());
    }
}
