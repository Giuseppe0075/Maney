package com.giuseppesica.maney.importer;

import static com.giuseppesica.maney.support.Api.id;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** Imports a small, made-up copy of the sheet's "Log Transazioni" tab as trades. */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class TradeImportIntegrationTest {

    private static final AtomicLong NEXT_ISIN = new AtomicLong(System.nanoTime() % 100_000_000L);
    private static final String HEADER = "Data,Ticker,Quantità,Prezzo d'acquisto,Commissioni,Valore di carico,Totale,,"
            + "Ticker,Valuta,Asset,Prezzo - Metodo 1 (G. Finance),Prezzo - Metodo 2 (ISIN),Prezzo - Metodo 3 (URL),"
            + "Tassazione\n";

    @Autowired
    private MockMvc mvc;

    private Api.User user;
    private long broker;
    private String worldIsin;
    private String goldIsin;

    @BeforeEach
    void setUp() throws Exception {
        user = new Api(mvc).newUser();
        broker = account("Broker", "EUR");
        worldIsin = isin();
        goldIsin = isin();
    }

    private String sheet() {
        return HEADER
                + "03/02/2025,World,\"10\",\"€ 20,00\",\"€ 1,00\",\"€ 200,00\",\"€ 201,00\",,World,EUR,Stock,AMS:WRLD,"
                + worldIsin + ",,\"26,0%\"\n"
                + "04/02/2025,Gold,\"2\",\"€ 50,00\",\"€ 0,00\",\"€ 100,00\",\"€ 100,00\",,Gold,EUR,Materie Prime,,"
                + goldIsin + ",,\"26,0%\"\n"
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
        user.get("/api/instruments").andExpect(jsonPath("$[?(@.isin == '" + worldIsin + "')]", hasSize(0)));
        user.get("/api/accounts/" + broker).andExpect(jsonPath("$.balance").value(0));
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
        user.get("/api/instruments")
                .andExpect(
                        jsonPath("$[?(@.isin == '" + worldIsin + "')].symbol").value("WRLD.AS"))
                .andExpect(jsonPath("$[?(@.isin == '" + goldIsin + "')].assetClass")
                        .value("COMMODITY"));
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

    /** A fresh ISIN with a valid check digit, so tests never share instruments. */
    private static String isin() {
        String body = "XS%09d".formatted(NEXT_ISIN.incrementAndGet());
        StringBuilder digits = new StringBuilder();
        for (char c : body.toCharArray()) {
            digits.append(Character.digit(c, 36));
        }
        int sum = 0;
        boolean doubleIt = true;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (doubleIt) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
            doubleIt = !doubleIt;
        }
        return body + (10 - sum % 10) % 10;
    }
}
