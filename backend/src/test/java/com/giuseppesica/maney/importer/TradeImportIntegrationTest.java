package com.giuseppesica.maney.importer;

import static com.giuseppesica.maney.support.Api.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import com.giuseppesica.maney.marketdata.model.ProductType;
import com.giuseppesica.maney.marketdata.service.IsinResolver;
import com.giuseppesica.maney.marketdata.service.MarketDataUnavailableException;
import com.giuseppesica.maney.marketdata.service.ResolvedInstrument;
import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestIsins;
import com.giuseppesica.maney.support.TestUsers;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Imports a small, made-up copy of the sheet's "Log Transazioni" tab as trades. Instruments are found by ISIN through a
 * fake resolver (market data is off in tests), as when added by hand.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfiguration.class, TradeImportIntegrationTest.FakeResolver.class})
class TradeImportIntegrationTest {

    /** Resolves the ISINs a test registers; an unregistered one is unknown, one in {@link #DOWN} unreachable. */
    @TestConfiguration
    static class FakeResolver {
        static final Map<String, ResolvedInstrument> KNOWN = new ConcurrentHashMap<>();
        static final Set<String> DOWN = ConcurrentHashMap.newKeySet();
        static final AtomicInteger CALLS = new AtomicInteger();

        @Bean
        IsinResolver isinResolver() {
            return isin -> {
                CALLS.incrementAndGet();
                if (DOWN.contains(isin)) {
                    throw new MarketDataUnavailableException("down");
                }
                return Optional.ofNullable(KNOWN.get(isin));
            };
        }
    }

    private static final String HEADER = "Data,Ticker,Quantità,Prezzo d'acquisto,Commissioni,Valore di carico,Totale,,"
            + "Ticker,Valuta,Asset,Prezzo - Metodo 1 (G. Finance),Prezzo - Metodo 2 (ISIN),Prezzo - Metodo 3 (URL),"
            + "Tassazione\n";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InstrumentRepository instruments;

    private Api.User user;
    private long broker;
    private String worldIsin;
    private String goldIsin;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        broker = account("Broker", "EUR");
        worldIsin = TestIsins.next();
        goldIsin = TestIsins.next();
        FakeResolver.KNOWN.put(
                worldIsin,
                new ResolvedInstrument(
                        "Vanguard FTSE All-World",
                        ProductType.ETF,
                        AssetClass.EQUITY,
                        "VWCE.DE",
                        "XETRA",
                        "EUR",
                        true));
        FakeResolver.KNOWN.put(
                goldIsin,
                new ResolvedInstrument(
                        "Physical Gold ETC", ProductType.ETC, AssetClass.COMMODITY, "PPFB.DE", "XETRA", "EUR", true));
    }

    private String sheet() {
        return HEADER
                + "03/02/2025,World,\"10\",\"€ 20,00\",\"€ 1,00\",\"€ 200,00\",\"€ 201,00\",,World,EUR,Stock,AMS:WRLD,"
                + worldIsin + ",,\"26,0%\"\n"
                + "04/02/2025,Gold,\"2\",\"€ 50,00\",\"€ 0,00\",\"€ 100,00\",\"€ 100,00\",,Gold,EUR,Materie Prime,,"
                + goldIsin + ",,\"12,5%\"\n"
                + "10/03/2025,World,\"5\",\"€ 22,00\",\"€ 0,00\",\"€ 110,00\",\"€ 110,00\",,,,,,,,\n"
                + "10/03/2025,World,\"-4\",\"€ 25,00\",\"€ 1,00\",\"€ 100,00\",\"€ 99,00\",,,,,,,,\n";
    }

    @Test
    void aDryRunReportsTradesAndSavesNothing() throws Exception {
        user.postCsv("/api/import/sheet/trades?accountId=" + broker, sheet())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.rowsRead").value(4))
                .andExpect(jsonPath("$.trades").value(4))
                .andExpect(jsonPath("$.duplicates").value(0))
                .andExpect(jsonPath("$.firstDate").value("2025-02-03"))
                .andExpect(jsonPath("$.lastDate").value("2025-03-10"))
                .andExpect(jsonPath("$.newInstruments", hasSize(2)))
                .andExpect(jsonPath("$.errors", hasSize(0)))
                // The sell row is flagged so the user checks its amount.
                .andExpect(jsonPath("$.warnings[?(@.row == 5)].message").exists())
                .andExpect(jsonPath("$.positions[?(@.instrument == 'World')].quantity")
                        .value(11))
                .andExpect(jsonPath("$.positions[?(@.instrument == 'Gold')].invested")
                        .value(100.0));

        user.get("/api/trades").andExpect(jsonPath("$.totalItems").value(0));
        // Not in the user's list, but resolved and saved: instruments are shared, so a dry run keeps them.
        user.get("/api/instruments").andExpect(jsonPath("$[?(@.isin == '" + worldIsin + "')]", hasSize(0)));
        assertThat(instruments.findByIsin(worldIsin)).isPresent();
        user.get("/api/accounts/" + broker).andExpect(jsonPath("$.balance").value(0));

        // The real import links them without resolving them again.
        int calls = FakeResolver.CALLS.get();
        user.postCsv("/api/import/sheet/trades?dryRun=false&accountId=" + broker, sheet())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newInstruments", hasSize(2)));
        assertThat(FakeResolver.CALLS.get()).isEqualTo(calls);
    }

    @Test
    void importsTradesAndIsIdempotent() throws Exception {
        user.postCsv("/api/import/sheet/trades?dryRun=false&accountId=" + broker, sheet())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.trades").value(4));

        // Cash: -201 (buy with fee) -100 -110 +99 (sell net of fee)
        user.get("/api/accounts/" + broker).andExpect(jsonPath("$.balance").value(-312.0));
        user.get("/api/trades").andExpect(jsonPath("$.totalItems").value(4));
        // The server's data, not the sheet's ticker or asset; the sheet's tax rate, and the ETC's usual treatment.
        user.get("/api/instruments")
                .andExpect(
                        jsonPath("$[?(@.isin == '" + worldIsin + "')].symbol").value("VWCE.DE"))
                .andExpect(jsonPath("$[?(@.isin == '" + worldIsin + "')].name").value("Vanguard FTSE All-World"))
                .andExpect(
                        jsonPath("$[?(@.isin == '" + worldIsin + "')].taxRate").value(0.26))
                .andExpect(jsonPath("$[?(@.isin == '" + goldIsin + "')].assetClass")
                        .value("COMMODITY"))
                .andExpect(
                        jsonPath("$[?(@.isin == '" + goldIsin + "')].taxRate").value(0.125))
                .andExpect(jsonPath("$[?(@.isin == '" + goldIsin + "')].taxTreatment")
                        .value("OTHER"));
        user.get("/api/holdings")
                .andExpect(jsonPath("$.positions", hasSize(2)))
                .andExpect(jsonPath("$.positions[?(@.isin == '" + worldIsin + "')].quantity")
                        .value(11));
        // Ledger side: trades are BUY/SELL transactions, never counted as income or expense.
        user.get("/api/transactions?kind=BUY")
                .andExpect(jsonPath("$.totalItems").value(3));

        user.postCsv("/api/import/sheet/trades?dryRun=false&accountId=" + broker, sheet())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades").value(0))
                .andExpect(jsonPath("$.duplicates").value(4))
                .andExpect(jsonPath("$.newInstruments", hasSize(0)));
        user.get("/api/trades").andExpect(jsonPath("$.totalItems").value(4));
        // Skipped rows don't repeat their warnings (the sell on row 5 warned the first time).
        user.postCsv("/api/import/sheet/trades?accountId=" + broker, sheet())
                .andExpect(jsonPath("$.warnings", hasSize(0)));
        // A wrong account is refused even when every row is a duplicate.
        user.postCsv("/api/import/sheet/trades?accountId=" + account("Dollars", "USD"), sheet())
                .andExpect(status().isBadRequest());
    }

    @Test
    void withoutAnAccountTheTradesMoveNoMoney() throws Exception {
        user.postCsv("/api/import/sheet/trades", sheet())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.trades").value(4));
        user.postCsv("/api/import/sheet/trades?dryRun=false", sheet())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades").value(4));

        user.get("/api/trades")
                .andExpect(jsonPath("$.totalItems").value(4))
                .andExpect(jsonPath("$.items[*].accountId", everyItem(nullValue())));
        user.get("/api/holdings")
                .andExpect(jsonPath("$.positions[?(@.isin == '" + worldIsin + "')].quantity")
                        .value(11));
        user.get("/api/accounts/" + broker).andExpect(jsonPath("$.balance").value(0));
        user.get("/api/transactions").andExpect(jsonPath("$.totalItems").value(0));

        // The rows are recognised again, with or without an account.
        user.postCsv("/api/import/sheet/trades?accountId=" + broker, sheet())
                .andExpect(jsonPath("$.duplicates").value(4))
                .andExpect(jsonPath("$.trades").value(0));
    }

    @Test
    void anOversellIsARowErrorAndBlocksTheImport() throws Exception {
        String csv = HEADER
                + "03/02/2025,World,\"1\",,,\"€ 10,00\",\"€ 10,00\",,World,EUR,Stock,,"
                + worldIsin + ",,\n"
                + "04/02/2025,World,\"-2\",,,\"€ 20,00\",\"€ 20,00\",,,,,,,,\n";

        user.postCsv("/api/import/sheet/trades?accountId=" + broker, csv)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].row").value(3))
                .andExpect(jsonPath("$.errors[0].message", containsString("exceeds")));

        user.postCsv("/api/import/sheet/trades?dryRun=false&accountId=" + broker, csv)
                .andExpect(status().isBadRequest());
        user.get("/api/trades").andExpect(jsonPath("$.totalItems").value(0));
        user.get("/api/instruments").andExpect(jsonPath("$[?(@.isin == '" + worldIsin + "')]", hasSize(0)));
    }

    @Test
    void rowErrorsAndFutureDatesAreReported() throws Exception {
        String csv = HEADER
                + "03/02/2025,World,\"1\",,,\"€ 10,00\",\"€ 10,00\",,World,EUR,Stock,," + worldIsin + ",,\n"
                + "03/02/2099,World,\"1\",,,\"€ 10,00\",\"€ 10,00\",,,,,,,,\n"
                + "04/02/2025,Unknown,\"1\",,,\"€ 10,00\",\"€ 10,00\",,,,,,,,\n";

        user.postCsv("/api/import/sheet/trades?accountId=" + broker, csv)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[0].row").value(3))
                .andExpect(jsonPath("$.errors[0].message", containsString("future")))
                .andExpect(jsonPath("$.errors[1].row").value(4));
    }

    @Test
    void anInstrumentAnotherUserAddedIsLinkedWithoutResolvingIt() throws Exception {
        String shared = TestIsins.next();
        instruments.save(new Instrument(shared, "Already here", "EUR", AssetClass.EQUITY));
        String csv = HEADER + "03/02/2025,Here,\"1\",,,\"€ 10,00\",\"€ 10,00\",,Here,EUR,Stock,," + shared + ",,\n";
        int calls = FakeResolver.CALLS.get();

        user.postCsv("/api/import/sheet/trades?dryRun=false", csv)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newInstruments", contains("Here")));

        assertThat(FakeResolver.CALLS.get()).isEqualTo(calls);
        user.get("/api/instruments")
                .andExpect(jsonPath("$[?(@.isin == '" + shared + "')].name").value("Already here"))
                .andExpect(jsonPath("$[?(@.isin == '" + shared + "')].taxRate").value(0.26));
    }

    @Test
    void anUnknownOrUnreachableIsinIsAnErrorAndBlocksTheImport() throws Exception {
        String unknown = TestIsins.next();
        String down = TestIsins.next();
        FakeResolver.DOWN.add(down);
        String csv = HEADER
                + "03/02/2025,World,\"1\",,,\"€ 10,00\",\"€ 10,00\",,World,EUR,Stock,," + worldIsin + ",,\n"
                + "03/02/2025,Mystery,\"1\",,,\"€ 10,00\",\"€ 10,00\",,Mystery,EUR,Stock,," + unknown + ",,\n"
                + "03/02/2025,Later,\"1\",,,\"€ 10,00\",\"€ 10,00\",,Later,EUR,Stock,," + down + ",,\n";

        user.postCsv("/api/import/sheet/trades?accountId=" + broker, csv)
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.errors[*].message", hasItem(containsString("no instrument with ISIN " + unknown))))
                .andExpect(jsonPath("$.errors[*].message", hasItem(containsString(down + " could not be looked up"))));
        user.postCsv("/api/import/sheet/trades?dryRun=false&accountId=" + broker, csv)
                .andExpect(status().isBadRequest());
        user.get("/api/trades").andExpect(jsonPath("$.totalItems").value(0));
        user.get("/api/instruments").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void theAccountMustBeTheUsersEurAccount() throws Exception {
        long usd = account("Dollars", "USD");
        long others = account(new Api(mvc).newUser(), "Theirs");

        user.postCsv("/api/import/sheet/trades?dryRun=false&accountId=" + usd, sheet())
                .andExpect(status().isBadRequest());
        user.postCsv("/api/import/sheet/trades?dryRun=false&accountId=" + others, sheet())
                .andExpect(status().isNotFound());
        user.get("/api/trades").andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void anotherTabIsRejected() throws Exception {
        user.postCsv("/api/import/sheet/trades?accountId=" + broker, "Data,Importo,Da,A\n01/01/2025,1,X,\n")
                .andExpect(status().isBadRequest());
    }

    private long account(String name, String currency) throws Exception {
        return id(user.post("/api/accounts", """
                        {"name":"%s","type":"BROKER","currency":"%s"}""".formatted(name, currency)).andExpect(status().isCreated()));
    }

    private static long account(Api.User owner, String name) throws Exception {
        return id(owner.post("/api/accounts", """
                        {"name":"%s","type":"BROKER","currency":"EUR"}""".formatted(name)).andExpect(status().isCreated()));
    }
}
