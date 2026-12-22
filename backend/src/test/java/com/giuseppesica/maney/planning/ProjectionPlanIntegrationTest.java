package com.giuseppesica.maney.planning;

import static org.hamcrest.Matchers.nullValue;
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
import org.springframework.test.web.servlet.ResultActions;

/** The saved assumptions of the net worth projection, through the API. */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, PlanningTestClock.class})
class ProjectionPlanIntegrationTest {

    private static final String PLAN = "/api/projection-plan";

    @Autowired
    private MockMvc mvc;

    private Api api;
    private Api.User user;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc);
        user = api.newUser();
    }

    private static void expectDefaults(ResultActions result) throws Exception {
        result.andExpect(status().isOk())
                .andExpect(jsonPath("$.monthly").value(nullValue()))
                .andExpect(jsonPath("$.rate").value(7))
                .andExpect(jsonPath("$.years").value(10))
                .andExpect(jsonPath("$.goal").value(nullValue()));
    }

    @Test
    void savesReplacesAndForgetsThePlanOfItsOwnerOnly() throws Exception {
        expectDefaults(user.get(PLAN));

        user.put(PLAN, """
                {"monthly":450.50,"rate":3.5,"years":20,"goal":100000}""").andExpect(status().isOk());
        user.get(PLAN)
                .andExpect(jsonPath("$.monthly").value(450.5))
                .andExpect(jsonPath("$.rate").value(3.5))
                .andExpect(jsonPath("$.years").value(20))
                .andExpect(jsonPath("$.goal").value(100000));
        expectDefaults(api.newUser().get(PLAN));

        user.put(PLAN, """
                {"monthly":null,"rate":-1,"years":5,"goal":null}""").andExpect(status().isOk());
        user.get(PLAN)
                .andExpect(jsonPath("$.monthly").value(nullValue()))
                .andExpect(jsonPath("$.rate").value(-1))
                .andExpect(jsonPath("$.goal").value(nullValue()));

        user.post("/api/user/me/delete-data", """
                {"confirm":"DELETE"}""").andExpect(status().is2xxSuccessful());
        expectDefaults(user.get(PLAN));
    }

    @Test
    void refusesImpossiblePlans() throws Exception {
        for (String plan : new String[] {"""
            {"monthly":-1,"rate":0,"years":10}""", """
            {"rate":50,"years":10}""", """
            {"rate":0,"years":0}""", """
            {"rate":0,"years":10,"goal":0}""", """
            {"years":10}"""}) {
            user.put(PLAN, plan).andExpect(status().isBadRequest());
        }
    }
}
