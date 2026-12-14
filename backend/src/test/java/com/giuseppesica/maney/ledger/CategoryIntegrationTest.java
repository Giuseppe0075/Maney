package com.giuseppesica.maney.ledger;

import static com.giuseppesica.maney.support.Api.id;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class CategoryIntegrationTest {

    @Autowired
    private MockMvc mvc;

    private Api.User user;

    @BeforeEach
    void newUser() throws Exception {
        user = new Api(mvc).newUser();
    }

    private long category(String json) throws Exception {
        return id(user.post("/api/categories", json).andExpect(status().isCreated()));
    }

    @Test
    void newUsersStartWithTheSpreadsheetCategories() throws Exception {
        user.get("/api/categories")
                .andExpect(jsonPath("$", hasSize(19)))
                .andExpect(jsonPath("$[*].name", hasItem("Mangiate e Bevute")))
                .andExpect(jsonPath("$[?(@.name == 'Sport')].emoji", contains("🎾")))
                .andExpect(jsonPath("$[0].name").value("Abbigliamento"));
    }

    @Test
    void categoriesHaveAtMostTwoLevels() throws Exception {
        long travel = category("""
                {"name":"Vacanze","emoji":"🏖️"}""");
        long trains = category("""
                {"name":"Treni","parentId":%d}""".formatted(travel));
        long home = category("""
                {"name":"Seconda casa"}""");

        user.post("/api/categories", """
                        {"name":"Frecce","parentId":%d}""".formatted(trains)).andExpect(status().isBadRequest());
        user.put("/api/categories/" + travel, """
                        {"name":"Vacanze","parentId":%d}""".formatted(home)).andExpect(status().isBadRequest());
        user.put("/api/categories/" + home, """
                        {"name":"Seconda casa","parentId":%d}""".formatted(home)).andExpect(status().isBadRequest());

        user.get("/api/categories")
                .andExpect(jsonPath("$[?(@.name == 'Vacanze')].children[*].name", contains("Treni")));
    }

    @Test
    void namesAreUniqueAmongSiblings() throws Exception {
        long travel = category("""
                {"name":"Vacanze"}""");
        category("""
                {"name":"Treni","parentId":%d}""".formatted(travel));

        user.post("/api/categories", """
                        {"name":"vacanze"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_NAME"));
        user.post("/api/categories", """
                        {"name":"TRENI","parentId":%d}""".formatted(travel)).andExpect(status().isConflict());
        // The same name under another parent is fine.
        category("""
                {"name":"Treni"}""");
    }

    @Test
    void usedOrNonEmptyCategoriesCannotBeDeleted() throws Exception {
        long travel = category("""
                {"name":"Vacanze"}""");
        long trains = category("""
                {"name":"Treni","parentId":%d}""".formatted(travel));
        long account = id(user.post("/api/accounts", """
                {"name":"Banca","type":"CHECKING","currency":"EUR"}"""));
        user.post("/api/transactions", """
                        {"date":"2026-01-01","kind":"EXPENSE","amount":1,"fromAccountId":%d,"categoryId":%d}""".formatted(account, trains)).andExpect(status().isCreated());

        user.delete("/api/categories/" + travel)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CATEGORY_HAS_SUBCATEGORIES"));
        user.delete("/api/categories/" + trains)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CATEGORY_IN_USE"));
        user.delete("/api/categories/" + category("""
                        {"name":"Inutile"}""")).andExpect(status().isNoContent());
    }

    private void expense(long account, long categoryId, LocalDate date, boolean counted) throws Exception {
        user.post("/api/transactions", """
                        {"date":"%s","kind":"EXPENSE","amount":1,"fromAccountId":%d,"categoryId":%d,"counted":%b}""".formatted(date, account, categoryId, counted))
                .andExpect(status().isCreated());
    }

    @Test
    void usageCountsTheCountedTransactionsOfTheWindowMostUsedFirst() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Rome"));
        long food = category("""
                {"name":"Cibo"}""");
        long fun = category("""
                {"name":"Svago"}""");
        long travel = category("""
                {"name":"Viaggio"}""");
        long trains = category("""
                {"name":"Treni","parentId":%d}""".formatted(travel));
        long account = id(user.post("/api/accounts", """
                {"name":"Banca","type":"CHECKING","currency":"EUR"}"""));
        expense(account, food, today, true);
        expense(account, food, today.minusDays(10), true);
        expense(account, food, today.minusDays(90), true);
        expense(account, food, today.minusDays(91), true); // before the window
        expense(account, food, today.plusDays(3), true); // planned, not used yet
        expense(account, fun, today.minusDays(5), true);
        expense(account, fun, today.minusDays(1), true);
        expense(account, fun, today, false); // not counted
        expense(account, trains, today.minusDays(3), true);
        expense(account, trains, today.minusDays(2), true);

        // Ties on count go to the most recently used; subcategories are not added to their parent.
        user.get("/api/categories/usage")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].categoryId", contains((int) food, (int) fun, (int) trains)))
                .andExpect(jsonPath("$[*].count", contains(3, 2, 2)))
                .andExpect(jsonPath(
                        "$[*].lastUsedOn",
                        contains(
                                today.toString(),
                                today.minusDays(1).toString(),
                                today.minusDays(2).toString())));
        user.get("/api/categories/usage?days=7")
                .andExpect(jsonPath("$[*].categoryId", contains((int) fun, (int) trains, (int) food)))
                .andExpect(jsonPath("$[*].count", contains(2, 2, 1)));
        user.get("/api/categories/usage?days=366").andExpect(jsonPath("$", hasSize(3)));
        user.get("/api/categories/usage?days=0").andExpect(status().isBadRequest());
        user.get("/api/categories/usage?days=367").andExpect(status().isBadRequest());
        user.get("/api/categories/usage?days=many").andExpect(status().isBadRequest());
    }

    @Test
    void usageIsPerUserAndNeedsLogin() throws Exception {
        long mine = category("""
                {"name":"Mia"}""");
        long account = id(user.post("/api/accounts", """
                {"name":"Banca","type":"CHECKING","currency":"EUR"}"""));
        expense(account, mine, LocalDate.now(ZoneId.of("Europe/Rome")), true);

        new Api(mvc)
                .newUser()
                .get("/api/categories/usage")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/categories/usage").andExpect(jsonPath("$[*].categoryId", contains((int) mine)));
        mvc.perform(get("/api/categories/usage")).andExpect(status().isUnauthorized());
    }

    @Test
    void anotherUsersCategoryIsNotFound() throws Exception {
        long mine = category("""
                {"name":"Mia"}""");
        Api.User other = new Api(mvc).newUser();

        other.post("/api/categories", """
                        {"name":"Sotto","parentId":%d}""".formatted(mine)).andExpect(status().isNotFound());
        other.put("/api/categories/" + mine, """
                        {"name":"Presa"}""").andExpect(status().isNotFound());
        other.delete("/api/categories/" + mine).andExpect(status().isNotFound());
    }

    @Test
    void aCategoryKeepsAHintForJev() throws Exception {
        long food = id(user.post("/api/categories", """
                        {"name":"Bar","hint":"  caffè e aperitivi  "}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.hint").value("caffè e aperitivi")));
        user.get("/api/categories").andExpect(jsonPath("$[?(@.name == 'Bar')].hint", contains("caffè e aperitivi")));

        // The update replaces every field: a blank or missing hint clears it.
        user.put("/api/categories/" + food, """
                        {"name":"Bar","hint":"   "}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hint").doesNotExist());
        user.put("/api/categories/" + food, """
                        {"name":"Bar","hint":"caffè"}""").andExpect(jsonPath("$.hint").value("caffè"));
        user.put("/api/categories/" + food, """
                        {"name":"Bar"}""").andExpect(jsonPath("$.hint").doesNotExist());

        user.put("/api/categories/" + food, """
                        {"name":"Bar","hint":"%s"}""".formatted("x".repeat(501)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
    }
}
