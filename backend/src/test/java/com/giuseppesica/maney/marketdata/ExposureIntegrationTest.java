package com.giuseppesica.maney.marketdata;

import static com.giuseppesica.maney.support.Api.id;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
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

/** {@code GET/PUT /api/instruments/{id}/exposure} against a real Postgres (docs/phase-7-analysis.md). */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class ExposureIntegrationTest {

    @Autowired
    private MockMvc mvc;

    private Api.User user;
    private long instrument;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        instrument = id(
                user.post("/api/instruments", """
                        {"isin":"%s","name":"World ETF","currency":"EUR","assetClass":"EQUITY"}""".formatted(TestIsins.next())).andExpect(status().isCreated()));
    }

    private String path() {
        return "/api/instruments/" + instrument + "/exposure";
    }

    private ResultActions put(String countries, String sectors) throws Exception {
        return user.put(path(), """
                {"countries":[%s],"sectors":[%s]}""".formatted(countries, sectors));
    }

    @Test
    void anInstrumentWithoutWeightsHasEmptyLists() throws Exception {
        user.get(path())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instrumentId").value(instrument))
                .andExpect(jsonPath("$.updatedAt").value(nullValue()))
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.sectors", empty()));
    }

    @Test
    void putReplacesBothListsSortedByWeight() throws Exception {
        put("""
                {"key":"jp","weight":5.1},{"key":"US","weight":63.2},{"key":"GB","weight":3.05}""", """
                {"key":"INFORMATION_TECHNOLOGY","weight":26.4}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instrumentId").value(instrument))
                .andExpect(jsonPath("$.updatedAt").value(notNullValue()))
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "JP", "GB")))
                .andExpect(jsonPath("$.countries[0].weight").value(63.2))
                .andExpect(jsonPath("$.countries[2].weight").value(3.05))
                .andExpect(jsonPath("$.sectors[0].key").value("INFORMATION_TECHNOLOGY"))
                .andExpect(jsonPath("$.sectors[0].weight").value(26.4));

        // Global like the instrument: another user sees the same weights.
        Api.User other = new Api(mvc).newUser();
        other.get(path())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", hasSize(3)))
                .andExpect(jsonPath("$.countries[1].key").value("JP"))
                .andExpect(jsonPath("$.countries[1].weight").value(5.1))
                .andExpect(jsonPath("$.updatedAt").value(notNullValue()));

        // Replacing clears what the new body leaves out.
        put("", """
                {"key":"FINANCIALS","weight":100}""").andExpect(status().isOk());
        user.get(path())
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.sectors", hasSize(1)))
                .andExpect(jsonPath("$.sectors[0].key").value("FINANCIALS"))
                .andExpect(jsonPath("$.sectors[0].weight").value(100.0));
    }

    @Test
    void factsheetRoundingUpToOneHundredPointZeroFiveIsAccepted() throws Exception {
        put("""
                {"key":"US","weight":60.03},{"key":"JP","weight":40.02}""", "").andExpect(status().isOk()).andExpect(jsonPath("$.countries", hasSize(2)));
    }

    @Test
    void unknownOrRepeatedKeysAreRejected() throws Exception {
        put("""
                {"key":"US","weight":50},{"key":"XX","weight":10}""", "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_KEY"))
                .andExpect(jsonPath("$.dimension").value("COUNTRY"))
                .andExpect(jsonPath("$.index").value(1))
                .andExpect(jsonPath("$.key").value("XX"));
        put("""
                {"key":"UK","weight":10}""", "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_KEY"));
        put("", """
                {"key":"TECHNOLOGY","weight":10}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_KEY"))
                .andExpect(jsonPath("$.dimension").value("SECTOR"))
                .andExpect(jsonPath("$.index").value(0));
        put("""
                {"key":"US","weight":50},{"key":"us","weight":10}""", "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_KEY"))
                .andExpect(jsonPath("$.index").value(1))
                .andExpect(jsonPath("$.key").value("US"));
        put("", """
                {"key":"ENERGY","weight":5},{"key":"ENERGY","weight":5}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_KEY"))
                .andExpect(jsonPath("$.dimension").value("SECTOR"));
    }

    @Test
    void listsAddingUpToMoreThanOneHundredAreRejected() throws Exception {
        put("""
                {"key":"US","weight":60.04},{"key":"JP","weight":40.02}""", "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_TOTAL"))
                .andExpect(jsonPath("$.dimension").value("COUNTRY"))
                .andExpect(jsonPath("$.total").value(100.06));
        put("", """
                {"key":"ENERGY","weight":70},{"key":"UTILITIES","weight":40}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXPOSURE_TOTAL"))
                .andExpect(jsonPath("$.dimension").value("SECTOR"));
    }

    @Test
    void invalidWeightsAndBodiesFailValidation() throws Exception {
        for (String weight : new String[] {"0", "-1", "100.01", "1.234"}) {
            put("""
                    {"key":"US","weight":%s}""".formatted(weight), "")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION"))
                    .andExpect(jsonPath("$.fieldErrors['countries[0].weight']").exists());
        }
        put("""
                {"key":"","weight":10}""", "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        // A missing list is left as it is.
        put("""
                {"key":"US","weight":60}""", """
                {"key":"ENERGY","weight":5}""").andExpect(status().isOk());
        user.put(path(), """
                        {"countries":[]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries", hasSize(0)))
                .andExpect(jsonPath("$.countriesOrigin").value(nullValue()))
                .andExpect(jsonPath("$.sectors[0].key").value("ENERGY"))
                .andExpect(jsonPath("$.sectorsOrigin").value("TYPED"));
        String tooMany = IntStream.range(0, 101)
                .mapToObj(i -> "{\"key\":\"US\",\"weight\":0.5}")
                .collect(Collectors.joining(","));
        put("", tooMany)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
    }

    @Test
    void aRejectedEditChangesNothing() throws Exception {
        put("""
                {"key":"US","weight":70}""", "").andExpect(status().isOk());
        put("""
                {"key":"US","weight":70},{"key":"XX","weight":1}""", "").andExpect(status().isBadRequest());
        user.get(path())
                .andExpect(jsonPath("$.countries", hasSize(1)))
                .andExpect(jsonPath("$.countries[0].weight").value(70.0));
    }

    @Test
    void unknownInstrumentsAre404AndAnonymousCallers401() throws Exception {
        user.get("/api/instruments/999999999/exposure").andExpect(status().isNotFound());
        user.put("/api/instruments/999999999/exposure", """
                        {"countries":[],"sectors":[]}""").andExpect(status().isNotFound());
        mvc.perform(get(path())).andExpect(status().isUnauthorized());
    }

    @Test
    void deletingTheInstrumentDeletesItsWeights() throws Exception {
        put("""
                {"key":"US","weight":70}""", """
                {"key":"ENERGY","weight":10}""").andExpect(status().isOk());
        user.delete("/api/instruments/" + instrument).andExpect(status().isNoContent());
        user.get(path()).andExpect(status().isNotFound());
    }

    @Test
    void withMarketDataOffLinkingAnswers503AndUnlinkingStillWorks() throws Exception {
        user.put(path() + "-source", """
                        {"url":"https://www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world"}""")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Market data is disabled"));
        user.post(path() + "-source/refresh", "").andExpect(status().isServiceUnavailable());
        user.delete(path() + "-source")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value(nullValue()));
        user.get(path()).andExpect(jsonPath("$.source").value(nullValue()));
    }
}
