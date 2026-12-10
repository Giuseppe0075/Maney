package com.giuseppesica.maney.illiquidasset;

import static com.giuseppesica.maney.support.Api.id;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class IlliquidAssetIntegrationTest {

    private static final String ASSETS = "/api/user/portfolio/illiquid-assets";

    @Autowired
    private MockMvc mvc;

    @Test
    void assetsAreManagedAndOnlyVisibleToTheirOwner() throws Exception {
        Api.User user = new Api(mvc).newUser();
        long car = id(user.post(ASSETS, """
                        {"name":"Auto","description":"Panda","estimatedValue":8500.50}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currency").value("EUR")));

        user.put(ASSETS + "/" + car, """
                        {"name":"Auto","description":"Panda 2019","estimatedValue":8000}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estimatedValue").value(8000.00));
        user.get("/api/user/portfolio")
                .andExpect(jsonPath("$.illiquidAssets", hasSize(1)))
                .andExpect(jsonPath("$.illiquidAssets[0].description").value("Panda 2019"));
        user.post(ASSETS, """
                        {"name":"Debito","estimatedValue":-1}""").andExpect(status().isBadRequest());

        Api.User other = new Api(mvc).newUser();
        other.get(ASSETS + "/" + car).andExpect(status().isNotFound());
        other.put(ASSETS + "/" + car, """
                        {"name":"Mia","estimatedValue":1}""").andExpect(status().isNotFound());
        other.delete(ASSETS + "/" + car).andExpect(status().isNotFound());
        other.get("/api/user/portfolio").andExpect(jsonPath("$.illiquidAssets", hasSize(0)));

        user.delete(ASSETS + "/" + car).andExpect(status().isNoContent());
        user.get(ASSETS).andExpect(jsonPath("$", hasSize(0)));
    }
}
