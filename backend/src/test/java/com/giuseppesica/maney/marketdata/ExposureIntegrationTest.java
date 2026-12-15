package com.giuseppesica.maney.marketdata;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.ExposureDimension;
import com.giuseppesica.maney.marketdata.model.InstrumentExposure;
import com.giuseppesica.maney.marketdata.model.InstrumentExposureRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestInstruments;
import com.giuseppesica.maney.support.TestIsins;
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

/**
 * {@code GET /api/instruments/{id}/exposure} against a real Postgres: read-only, the weights come from the server's
 * automatic reads (docs/shared-instruments.md), and only for an instrument in the user's list.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class ExposureIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentRepository instruments;

    @Autowired
    private InstrumentExposureRepository exposures;

    private Api.User user;
    private long instrument;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        instrument = TestInstruments.add(instruments, user, TestIsins.next(), null);
    }

    private String path() {
        return "/api/instruments/" + instrument + "/exposure";
    }

    @Test
    void anInstrumentWithoutWeightsHasEmptyLists() throws Exception {
        user.get(path())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instrumentId").value(instrument))
                .andExpect(jsonPath("$.updatedAt").value(nullValue()))
                .andExpect(jsonPath("$.countries", empty()))
                .andExpect(jsonPath("$.sectors", empty()))
                .andExpect(jsonPath("$.source").value(nullValue()));
    }

    @Test
    void theStoredWeightsAreListedByWeight() throws Exception {
        exposures.saveAll(List.of(
                new InstrumentExposure(instrument, ExposureDimension.COUNTRY, "JP", new BigDecimal("5.1")),
                new InstrumentExposure(instrument, ExposureDimension.COUNTRY, "US", new BigDecimal("63.2")),
                new InstrumentExposure(instrument, ExposureDimension.COUNTRY, "GB", new BigDecimal("3.05")),
                new InstrumentExposure(
                        instrument, ExposureDimension.SECTOR, "INFORMATION_TECHNOLOGY", new BigDecimal("26.4"))));

        user.get(path())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countries[*].key").value(contains("US", "JP", "GB")))
                .andExpect(jsonPath("$.countries[2].weight").value(3.05))
                .andExpect(jsonPath("$.sectors[0].key").value("INFORMATION_TECHNOLOGY"));
    }

    @Test
    void anInstrumentNotInTheListIs404AndAnonymousCallers401() throws Exception {
        user.get("/api/instruments/999999999/exposure").andExpect(status().isNotFound());
        // In Maney (another user's list), but not in this user's.
        new Api(mvc).newUser().get(path()).andExpect(status().isNotFound());
        mvc.perform(get(path())).andExpect(status().isUnauthorized());

        // Removed from the list: no longer readable, though the shared weights stay.
        user.delete("/api/instruments/" + instrument).andExpect(status().isNoContent());
        user.get(path()).andExpect(status().isNotFound());
    }

    @Test
    void weightsAndTheirSourcesCannotBeSetByHand() throws Exception {
        user.put(path(), """
                        {"countries":[{"key":"US","weight":70}],"sectors":[]}""").andExpect(status().isMethodNotAllowed());
        user.put(path() + "-source", """
                        {"url":"https://www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world"}""").andExpect(status().isNotFound());
        user.delete(path() + "-source").andExpect(status().isNotFound());
        user.post(path() + "-source/refresh", "").andExpect(status().isNotFound());
    }
}
