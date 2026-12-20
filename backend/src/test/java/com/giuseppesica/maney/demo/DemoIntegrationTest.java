package com.giuseppesica.maney.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.ProductType;
import com.giuseppesica.maney.marketdata.service.IsinResolver;
import com.giuseppesica.maney.marketdata.service.ResolvedInstrument;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** A demo account resets to made-up data; every other account gets a 404 and keeps its data. */
@SpringBootTest(properties = {TestUsers.ALLOW_LIST, "maney.registration.demo-emails=demo@maney.test"})
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, DemoIntegrationTest.Resolver.class})
class DemoIntegrationTest {

    /** The plan's ETFs, as the price source would find them (market data is off in tests). */
    @TestConfiguration
    static class Resolver {
        @Bean
        IsinResolver isinResolver() {
            Map<String, ResolvedInstrument> known = Map.of(
                    "IE00B4L5Y983",
                    etf("iShares Core MSCI World", AssetClass.EQUITY),
                    "IE00BKM4GZ66",
                    etf("iShares Core MSCI EM IMI", AssetClass.EQUITY),
                    "IE00BH04GL39",
                    etf("Vanguard EUR Eurozone Government Bond", AssetClass.BOND),
                    "IE00B4ND3602",
                    new ResolvedInstrument(
                            "iShares Physical Gold", ProductType.ETC, AssetClass.COMMODITY, null, null, null, false));
            return isin -> Optional.ofNullable(known.get(isin));
        }

        private static ResolvedInstrument etf(String name, AssetClass assetClass) {
            return new ResolvedInstrument(name, ProductType.ETF, assetClass, null, null, null, false);
        }
    }

    @Autowired
    private MockMvc mvc;

    private Api api;

    @BeforeEach
    void setUp() {
        api = new Api(mvc);
    }

    @Test
    void resetLoadsDemoDataAndCanBeRepeated() throws Exception {
        Api.User other = api.newUser();
        other.post("/api/accounts", """
                {"name":"Mine","type":"CHECKING","currency":"EUR"}""").andExpect(status().isCreated());
        Api.User demo = api.newUser("demo@maney.test");
        demo.get("/api/user/me").andExpect(jsonPath("$.demo").value(true));

        demo.post("/api/demo/reset", "{}").andExpect(status().isNoContent());
        long transactions = checkDemoData(demo);

        // A second reset starts again from scratch: the same data, nothing doubled.
        demo.post("/api/demo/reset", "{}").andExpect(status().isNoContent());
        assertThat(checkDemoData(demo)).isEqualTo(transactions);

        List<String> otherAccounts = Api.read(other.get("/api/accounts"), "$[*].name");
        assertThat(otherAccounts).containsExactly("Mine");
    }

    @Test
    void otherAccountsCannotReset() throws Exception {
        Api.User user = api.newUser();
        user.get("/api/user/me").andExpect(jsonPath("$.demo").value(false));
        user.post("/api/accounts", """
                {"name":"Mine","type":"CHECKING","currency":"EUR"}""").andExpect(status().isCreated());

        user.post("/api/demo/reset", "{}").andExpect(status().isNotFound());

        List<String> accounts = Api.read(user.get("/api/accounts"), "$[*].name");
        assertThat(accounts).containsExactly("Mine");
    }

    /** Checks what a reset leaves and returns the number of movements. */
    private long checkDemoData(Api.User demo) throws Exception {
        List<String> names = Api.read(demo.get("/api/accounts"), "$[*].name");
        assertThat(names).containsExactlyInAnyOrder("Conto corrente", "Revolut", "Conto investimenti", "Contanti");
        List<Object> balances = Api.read(demo.get("/api/accounts"), "$[*].balance");
        assertThat(balances)
                .allSatisfy(b -> assertThat(new BigDecimal(b.toString())).isNotNegative());

        Number trades = Api.read(demo.get("/api/trades?size=1"), "$.totalItems");
        assertThat(trades.intValue()).isGreaterThanOrEqualTo(4 * 35);
        List<Object> budgets = Api.read(demo.get("/api/budgets"), "$[*].id");
        assertThat(budgets).hasSize(4);

        List<String> imports = Api.read(demo.get("/api/bank-imports"), "$[*].status");
        assertThat(imports).containsExactly("REVIEW");
        Number rows = Api.read(demo.get("/api/bank-imports"), "$[0].rowsRead");
        assertThat(rows.intValue()).isEqualTo(15);

        Number transactions = Api.read(demo.get("/api/transactions?size=1"), "$.totalItems");
        assertThat(transactions.longValue()).isGreaterThan(1000);
        return transactions.longValue();
    }
}
