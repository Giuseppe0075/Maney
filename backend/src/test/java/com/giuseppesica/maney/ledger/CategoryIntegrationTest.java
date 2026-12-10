package com.giuseppesica.maney.ledger;

import static com.giuseppesica.maney.support.Api.id;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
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
                        {"name":"vacanze"}""").andExpect(status().isConflict());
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

        user.delete("/api/categories/" + travel).andExpect(status().isConflict());
        user.delete("/api/categories/" + trains).andExpect(status().isConflict());
        user.delete("/api/categories/" + category("""
                        {"name":"Inutile"}""")).andExpect(status().isNoContent());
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
}
