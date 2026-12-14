package com.giuseppesica.maney.dashboard;

import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The saved dashboard layout through the API (docs/dashboard-widgets.md, "Backend"). */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class DashboardLayoutIntegrationTest {

    private static final String LAYOUT = "/api/dashboard/layout";

    /** Three widgets, one with a setting; placed on lg and xs, sm left to the frontend. */
    private static final String FULL = """
            {"widgets":[
                {"id":"netWorth","type":"netWorth"},
                {"id":"allocation","type":"allocation","settings":{}},
                {"id":"3f2b9c1e-7a4d-4e8b-9c0a-1b2c3d4e5f60","type":"breakdown","settings":{"dimension":"country"}}
             ],
             "layouts":{
                "lg":[{"i":"netWorth","x":0,"y":0,"w":12,"h":3},
                      {"i":"allocation","x":0,"y":3,"w":6,"h":8},
                      {"i":"3f2b9c1e-7a4d-4e8b-9c0a-1b2c3d4e5f60","x":6,"y":3,"w":6,"h":8}],
                "xs":[{"i":"allocation","x":0,"y":0,"w":1,"h":8},
                      {"i":"netWorth","x":0,"y":1,"w":1,"h":3}]
             }}""";

    private static final String SMALL = """
            {"widgets":[{"id":"cashFlow","type":"cashFlow"}],
             "layouts":{"lg":[{"i":"cashFlow","x":0,"y":0,"w":12,"h":9}]}}""";

    @Autowired
    private MockMvc mvc;

    private Api.User user;

    @BeforeEach
    void newUser() throws Exception {
        user = new Api(mvc).newUser();
    }

    private static void expectNoLayout(Api.User owner) throws Exception {
        String body = owner.get(LAYOUT)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(body).isEqualTo("{\"layout\":null}");
    }

    private static void expectFull(ResultActions result) throws Exception {
        result.andExpect(status().isOk())
                .andExpect(jsonPath(
                        "$.layout.widgets[*].id",
                        contains("netWorth", "allocation", "3f2b9c1e-7a4d-4e8b-9c0a-1b2c3d4e5f60")))
                .andExpect(jsonPath("$.layout.widgets[*].type", contains("netWorth", "allocation", "breakdown")))
                // An omitted settings stays omitted; an empty one stays empty.
                .andExpect(jsonPath("$.layout.widgets[0].settings").doesNotExist())
                .andExpect(jsonPath("$.layout.widgets[1].settings").isEmpty())
                .andExpect(jsonPath("$.layout.widgets[2].settings.dimension").value("country"))
                .andExpect(jsonPath("$.layout.layouts.lg", hasSize(3)))
                .andExpect(jsonPath("$.layout.layouts.lg[2].i").value("3f2b9c1e-7a4d-4e8b-9c0a-1b2c3d4e5f60"))
                .andExpect(jsonPath("$.layout.layouts.lg[2].x").value(6))
                .andExpect(jsonPath("$.layout.layouts.lg[2].y").value(3))
                .andExpect(jsonPath("$.layout.layouts.lg[2].w").value(6))
                .andExpect(jsonPath("$.layout.layouts.lg[2].h").value(8))
                .andExpect(jsonPath("$.layout.layouts.xs[*].i", contains("allocation", "netWorth")))
                .andExpect(jsonPath("$.layout.layouts.sm").doesNotExist());
    }

    @Test
    void savesReplacesAndResetsTheLayout() throws Exception {
        expectNoLayout(user);

        expectFull(user.put(LAYOUT, FULL));
        expectFull(user.get(LAYOUT));

        user.put(LAYOUT, SMALL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.layout.widgets[*].id", contains("cashFlow")));
        Map<String, Object> layouts = read(user.get(LAYOUT), "$.layout.layouts");
        assertThat(layouts).containsOnlyKeys("lg");
        user.get(LAYOUT).andExpect(jsonPath("$.layout.widgets", hasSize(1)));

        user.delete(LAYOUT).andExpect(status().isNoContent());
        expectNoLayout(user);
        // Resetting again, with nothing saved, is fine.
        user.delete(LAYOUT).andExpect(status().isNoContent());
        expectNoLayout(user);

        // An empty dashboard is a layout too.
        user.put(LAYOUT, """
                        {"widgets":[],"layouts":{}}""").andExpect(status().isOk()).andExpect(jsonPath("$.layout.widgets", hasSize(0)));
    }

    @Test
    void usersDoNotSeeEachOthersLayouts() throws Exception {
        Api.User other = new Api(mvc).newUser();
        user.put(LAYOUT, FULL).andExpect(status().isOk());

        expectNoLayout(other);
        other.put(LAYOUT, SMALL).andExpect(status().isOk());
        expectFull(user.get(LAYOUT));

        other.delete(LAYOUT).andExpect(status().isNoContent());
        expectFull(user.get(LAYOUT));
        expectNoLayout(other);
    }

    @Test
    void rejectsInvalidLayoutsAndKeepsTheSavedOne() throws Exception {
        user.put(LAYOUT, FULL).andExpect(status().isOk());

        // Only lg, sm and xs.
        expectValidationError(user.put(LAYOUT, """
                        {"widgets":[{"id":"a","type":"netWorth"}],
                         "layouts":{"md":[{"i":"a","x":0,"y":0,"w":4,"h":4}]}}"""), "layouts[md]");
        // 51 widgets.
        String widgets = IntStream.rangeClosed(1, 51)
                .mapToObj(n -> "{\"id\":\"w%d\",\"type\":\"breakdown\"}".formatted(n))
                .collect(Collectors.joining(","));
        expectValidationError(user.put(LAYOUT, """
                        {"widgets":[%s],"layouts":{}}""".formatted(widgets)), "widgets");
        // Wider than 12 columns.
        expectValidationError(user.put(LAYOUT, """
                        {"widgets":[{"id":"a","type":"netWorth"}],
                         "layouts":{"lg":[{"i":"a","x":0,"y":0,"w":13,"h":4}]}}"""), "layouts[lg][0].w");
        // A missing x (boxed, so it is a validation error, not a parse error).
        expectValidationError(user.put(LAYOUT, """
                        {"widgets":[{"id":"a","type":"netWorth"}],
                         "layouts":{"lg":[{"i":"a","y":0,"w":4,"h":4}]}}"""), "layouts[lg][0].x");
        // Ids and types are short and plain.
        expectValidationError(user.put(LAYOUT, """
                        {"widgets":[{"id":"a b","type":"net-worth"}],"layouts":{}}"""), "widgets[0].id");
        // A setting value too long.
        expectValidationError(user.put(LAYOUT, """
                        {"widgets":[{"id":"a","type":"breakdown","settings":{"dimension":"%s"}}],"layouts":{}}""".formatted("x".repeat(101))), "widgets[0].settings[dimension]");

        // A grid item naming no widget.
        user.put(LAYOUT, """
                        {"widgets":[{"id":"a","type":"netWorth"}],
                         "layouts":{"sm":[{"i":"b","x":0,"y":0,"w":4,"h":4}]}}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Grid item b on sm names no widget"));
        // The same widget placed twice on one breakpoint (once per breakpoint is fine).
        user.put(LAYOUT, """
                        {"widgets":[{"id":"a","type":"netWorth"}],
                         "layouts":{"lg":[{"i":"a","x":0,"y":0,"w":4,"h":4},{"i":"a","x":4,"y":0,"w":4,"h":4}]}}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Grid item a appears twice on lg"));
        // Two widgets with the same id.
        user.put(LAYOUT, """
                        {"widgets":[{"id":"a","type":"breakdown"},{"id":"a","type":"cashFlow"}],"layouts":{}}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Duplicate widget id a"));

        expectFull(user.get(LAYOUT));
    }

    private static void expectValidationError(ResultActions result, String field) throws Exception {
        result.andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"))
                .andExpect(jsonPath("$.fieldErrors['" + field + "']").exists());
    }

    @Test
    void deletingAllDataResetsTheLayout() throws Exception {
        user.put(LAYOUT, FULL).andExpect(status().isOk());

        user.post("/api/user/me/delete-data", """
                        {"confirm":"DELETE"}""").andExpect(status().isNoContent());

        expectNoLayout(user);
    }
}
