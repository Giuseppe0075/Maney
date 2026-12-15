package com.giuseppesica.maney.user;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** "Delete all my data": everything goes, the login and other users' data stay. */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class DeleteDataIntegrationTest {

    private static final String DELETE = "/api/user/me/delete-data";

    private static final String SHEET = """
            Data,Categoria,Sottocategoria,Importo,Note,Da,A,Tag
            01/11/2026,💼 Stipendio,,"2.000,00",Novembre,,Revolut,
            05/11/2026,🧪 Esperimenti,Provetta,"12,50",,Revolut,,laboratorio
            06/11/2026,,,"300,00",,Revolut,Broker,
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentRepository instruments;

    private Api.User user;

    @BeforeEach
    void newUser() throws Exception {
        user = new Api(mvc).newUser();
    }

    @Test
    void deletesEverythingButTheLoginAndStartsAgainWithTheDefaultCategories() throws Exception {
        List<Map<String, Object>> defaults = read(user.get("/api/categories"), "$");
        user.postCsv("/api/import/sheet?dryRun=false", SHEET).andExpect(status().isOk());
        List<Map<String, Object>> accounts = read(user.get("/api/accounts"), "$");
        Object broker = accounts.stream()
                .filter(a -> "Broker".equals(a.get("name")))
                .findFirst()
                .orElseThrow()
                .get("id");
        Instrument etf = instruments.save(new Instrument(TestIsins.next(), "Wipe ETF", "EUR", AssetClass.EQUITY));
        user.addInstrument(etf.getIsin());
        user.post("/api/trades", """
                        {"date":"2026-11-07","side":"BUY","instrumentId":%d,"accountId":%s,"quantity":2,"amount":200}""".formatted(etf.getId(), broker)).andExpect(status().isCreated());
        user.post("/api/user/portfolio/illiquid-assets", """
                        {"name":"Auto","estimatedValue":8000}""").andExpect(status().isCreated());

        String key = read(user.post("/api/upload-key", "{}"), "$.key");
        sendFromPhone(key).andExpect(status().isCreated());

        Api.User other = new Api(mvc).newUser();
        long othersAccount = id(other.post("/api/accounts", """
                        {"name":"Mio","type":"CHECKING","currency":"EUR"}""").andExpect(status().isCreated()));
        // Several users' assets, so asset ids and portfolio keys differ.
        for (int i = 0; i < 3; i++) {
            other.post("/api/user/portfolio/illiquid-assets", """
                            {"name":"Casa %d","estimatedValue":100000}""".formatted(i)).andExpect(status().isCreated());
        }

        // Without the confirmation word nothing happens.
        user.post(DELETE, """
                        {"confirm":"cancella"}""").andExpect(status().isBadRequest());
        user.post(DELETE, "{}").andExpect(status().isBadRequest());
        user.get("/api/transactions").andExpect(jsonPath("$.totalItems").value(4));

        user.post(DELETE, """
                        {"confirm":"DELETE"}""").andExpect(status().isNoContent());

        user.get("/api/accounts").andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/transactions").andExpect(jsonPath("$.totalItems").value(0));
        user.get("/api/trades").andExpect(jsonPath("$.totalItems").value(0));
        user.get("/api/instruments").andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/tags").andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/shared-statements").andExpect(jsonPath("$", hasSize(0)));
        sendFromPhone(key).andExpect(status().isUnauthorized());
        user.get("/api/user/portfolio").andExpect(jsonPath("$.illiquidAssets", hasSize(0)));
        List<Map<String, Object>> categories = read(user.get("/api/categories"), "$");
        assertThat(categories)
                .extracting(c -> c.get("name"))
                .containsExactlyElementsOf(
                        defaults.stream().map(c -> c.get("name")).toList());
        // Still logged in, the instrument is shared and stays, the other user's data is untouched.
        user.get("/api/user/me").andExpect(status().isOk());
        assertThat(instruments.findById(etf.getId())).isPresent();
        other.get("/api/accounts/" + othersAccount).andExpect(status().isOk());
        other.get("/api/user/portfolio").andExpect(jsonPath("$.illiquidAssets", hasSize(3)));

        // The same sheet imports again from scratch.
        user.postCsv("/api/import/sheet?dryRun=false", SHEET)
                .andExpect(jsonPath("$.transactions").value(3))
                .andExpect(jsonPath("$.duplicates").value(0));
    }

    private ResultActions sendFromPhone(String key) throws Exception {
        return mvc.perform(post("/api/shared-statements")
                .header("Authorization", "Bearer " + key)
                .content("Data,Importo\n2026-11-01,1\n"));
    }
}
