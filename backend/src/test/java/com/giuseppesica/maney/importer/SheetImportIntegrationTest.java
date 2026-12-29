package com.giuseppesica.maney.importer;

import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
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

/** Imports a small copy of the spreadsheet's "Log Entrate/Uscite" tab, as Google Sheets downloads it. */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class SheetImportIntegrationTest {

    private static final String HEADER = "Informazioni cronologiche,Data,Categoria,💼 Stipendio,🛒 Spesa,🎾 Sport,"
            + "Sottocategoria,Importo per pivot E/U,Importo,Note,Da,A,Tracciamento in Entrate/Uscite,Tag,,"
            + "SUM di Importo per pivot E/U\n";

    /** Rows 2-9 of the sheet; row 8 has an impossible date. */
    private static final String ROWS = """
            09/12/2026 13.15.00,30/11/2026,🎾 Sport,,,Palestra,Palestra,"-55,65","55,65",,Revolut - Principale,,,,,2026-gen
            01/12/2026 09.00.00,27/11/2026,💼 Stipendio,Stipendio,,,Stipendio,"1.850,00","1.850,00",Novembre,,Revolut - Principale,,,,
            02/12/2026 10.00.00,28/11/2026,📈 Investimenti,,,,ETF,"0,00","200,00",,Revolut - Principale,Trade Republic,No,,,
            03/12/2026 11.00.00,01/12/2026,🛒 Spesa,,Supermercato,,,"-12,30","12,30",,Trade Republic,,,"vacanza, roma",,
            ,,,,,,,,,,,,,,,€ 0,00
            03/12/2026 11.00.00,01/12/2026,🛒 Spesa,,Supermercato,,,"-12,30","12,30",,Trade Republic,,,"vacanza, roma",,
            04/12/2026 12.00.00,31/02/2026,🛒 Spesa,,Altro,,Altro,"-1,00","1,00",,Trade Republic,,,,,
            05/12/2026 08.00.00,02/12/2026,🧪 Esperimenti,,,,,"-7,50","7,50",,Contanti,,No,,,
            """;

    private static final String VALID = HEADER + ROWS.replaceAll("(?m)^.*31/02/2026.*\\n", "");

    @Autowired
    private MockMvc mvc;

    private Api.User user;

    @BeforeEach
    void newUser() throws Exception {
        user = new Api(mvc).newUser();
    }

    @Test
    void aDryRunReportsWhatWouldHappenAndSavesNothing() throws Exception {
        user.postCsv("/api/import/sheet", HEADER + ROWS)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.rowsRead").value(7))
                .andExpect(jsonPath("$.transactions").value(6))
                .andExpect(jsonPath("$.errors[0].row").value(8))
                .andExpect(jsonPath("$.newAccounts", contains("Revolut - Principale", "Trade Republic", "Contanti")))
                .andExpect(jsonPath("$.newCategories", hasItem("🎾 Sport › Palestra")))
                .andExpect(jsonPath("$.newCategories", hasItem("🧪 Esperimenti")))
                // Sport already exists (default categories): only its subcategory is new.
                .andExpect(jsonPath("$.newCategories", not(hasItem("🎾 Sport"))))
                .andExpect(jsonPath("$.firstDate").value("2026-11-27"))
                .andExpect(jsonPath("$.lastDate").value("2026-12-02"));

        user.get("/api/accounts").andExpect(jsonPath("$", hasSize(0)));
        user.get("/api/transactions").andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void aFileWithErrorsIsNotImported() throws Exception {
        user.postCsv("/api/import/sheet?dryRun=false", HEADER + ROWS).andExpect(status().isBadRequest());

        user.get("/api/accounts").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void importsMovementsAccountsAndCategoriesOnce() throws Exception {
        user.postCsv("/api/import/sheet?dryRun=false", VALID)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.transactions").value(6))
                .andExpect(jsonPath("$.errors", hasSize(0)));

        List<Map<String, Object>> accounts = read(user.get("/api/accounts"), "$");
        assertThat(accounts)
                .extracting(a -> a.get("name") + " " + a.get("type") + " " + a.get("balance"))
                .containsExactly(
                        "Contanti CASH -7.5", "Revolut - Principale CHECKING 1594.35", "Trade Republic CHECKING 175.4");

        user.get("/api/transactions?kind=TRANSFER")
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].counted").value(false))
                .andExpect(jsonPath("$.items[0].imported").value(true))
                .andExpect(jsonPath("$.items[0].recurring").value(false));
        user.get("/api/transactions?tag=roma")
                .andExpect(jsonPath("$.totalItems").value(2));
        user.get("/api/transactions?q=novembre")
                .andExpect(jsonPath("$.items[0].kind").value("INCOME"))
                .andExpect(jsonPath("$.items[0].counted").value(true));
        // "Tracciamento: No" on an expense: kept out of income/expense.
        user.get("/api/transactions?accountId=" + accountId(accounts, "Contanti"))
                .andExpect(jsonPath("$.items[0].counted").value(false));
        user.get("/api/categories")
                .andExpect(jsonPath("$[?(@.name == 'Spesa')].children[*].name", contains("Supermercato")))
                .andExpect(jsonPath("$[?(@.name == 'Esperimenti')].emoji", contains("🧪")));

        // The same file again adds nothing.
        user.postCsv("/api/import/sheet?dryRun=false", VALID)
                .andExpect(jsonPath("$.transactions").value(0))
                .andExpect(jsonPath("$.duplicates").value(6))
                .andExpect(jsonPath("$.newAccounts", hasSize(0)));
        user.get("/api/transactions").andExpect(jsonPath("$.totalItems").value(6));
    }

    @Test
    void anotherTabIsRejected() throws Exception {
        user.postCsv("/api/import/sheet", "Date,Liquidity,Total\n01/2024,\"€ 1.004,34\",\"€ 1.004,34\"\n")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", org.hamcrest.Matchers.containsString("Date, Amount, From and To")));
    }

    /** The templates the import page offers (frontend/src/utils/importTemplate.ts): same movements in both languages. */
    @Test
    void importsTheItalianAndTheEnglishTemplate() throws Exception {
        String italian = """
                \uFEFFData;Importo;Da;A;Categoria;Sottocategoria;Note;Tag;Conteggia
                01/01/2026;1.000,00;Saldo iniziale;Banca;;;;;
                14/01/2026;12,50;Banca;;Spesa;Supermercato;Mercato;;
                28/01/2026;1.500,00;;Banca;Stipendio;;Gennaio;;
                30/01/2026;300,00;Banca;Risparmi;;;Da parte;;
                07/02/2026;120,00;Banca;;Altro;;Prestito a un amico;;no
                """;
        String english = """
                \uFEFFDate,Amount,From,To,Category,Subcategory,Notes,Tags,Counted
                2026-01-01,1000.00,Opening balance,Bank,,,,,
                2026-01-14,12.50,Bank,,Groceries,Supermarket,Market,,
                2026-01-28,1500.00,,Bank,Salary,,January,,
                2026-01-30,300.00,Bank,Savings,,,Set aside,,
                2026-02-07,120.00,Bank,,Other,,Loan to a friend,,no
                """;
        for (String csv : List.of(italian, english)) {
            Api.User importer = new Api(mvc).newUser();
            importer.postCsv("/api/import/sheet?dryRun=false", csv)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.transactions").value(5))
                    .andExpect(jsonPath("$.warnings", hasSize(0)));
            List<Map<String, Object>> accounts = read(importer.get("/api/accounts"), "$");
            assertThat(accounts)
                    .extracting(a -> a.get("balance").toString())
                    .containsExactlyInAnyOrder("2067.5", "300.0");
            // Lent money lowers the balance without counting as an expense.
            importer.get("/api/transactions?kind=EXPENSE")
                    .andExpect(jsonPath("$.items[0].counted").value(false))
                    .andExpect(jsonPath("$.items[1].counted").value(true));
        }
    }

    @Test
    void openingBalancesAreAdjustmentsAddedOnce() throws Exception {
        String csv = """
                Data;Importo;Da;A;Categoria
                31/10/2025;42,21;Saldo iniziale;Banca;
                31/10/2025;10,00;Carta;saldo iniziale;
                03/11/2025;20,00;Banca;;Spesa
                """;
        user.postCsv("/api/import/sheet?dryRun=false", csv)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactions").value(3))
                .andExpect(jsonPath("$.warnings", hasSize(0)))
                .andExpect(jsonPath("$.accountTotals[*].net", contains(22.21, -10.00)));
        List<Map<String, Object>> accounts = read(user.get("/api/accounts"), "$");
        assertThat(accounts)
                .extracting(a -> a.get("name") + " " + a.get("balance"))
                .containsExactly("Banca 22.21", "Carta -10.0");
        user.get("/api/transactions?kind=ADJUSTMENT")
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].counted").value(false));

        // Again, with the opening balance corrected in the file: the account keeps the one it has.
        user.postCsv("/api/import/sheet?dryRun=false", csv.replace("42,21", "50,00"))
                .andExpect(jsonPath("$.transactions").value(0))
                .andExpect(jsonPath("$.duplicates").value(3));
    }

    @Test
    void anOpeningBalanceDoesNotTouchAnAccountWithMovements() throws Exception {
        user.postCsv("/api/import/sheet?dryRun=false", "Data,Importo,Da,A,Categoria\n03/11/2025,20,Banca,,Spesa\n")
                .andExpect(status().isOk());
        user.postCsv("/api/import/sheet?dryRun=false", "Data,Importo,Da,A\n31/10/2025,100,Saldo iniziale,banca\n")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactions").value(0))
                .andExpect(jsonPath("$.warnings[0].row").value(2));
        user.get("/api/accounts").andExpect(jsonPath("$[0].balance").value(-20.0));

        user.postCsv("/api/import/sheet", """
                        Data,Importo,Da,A
                        31/10/2025,100,Saldo iniziale,
                        31/10/2025,100,Saldo iniziale,Nuovo
                        01/11/2025,50,Saldo iniziale,nuovo
                        """).andExpect(jsonPath("$.errors[*].row", contains(2, 4)));
    }

    @Test
    void anAccountInAnotherCurrencyIsARowError() throws Exception {
        user.post("/api/accounts", "{\"name\": \"Dollars\", \"type\": \"CHECKING\", \"currency\": \"USD\"}")
                .andExpect(status().isCreated());
        String csv = "Date,Amount,From,To,Category\n2026-01-14,100.00,dollars,,Other\n";

        user.postCsv("/api/import/sheet", csv)
                .andExpect(jsonPath("$.transactions").value(0))
                .andExpect(jsonPath("$.errors[0].row").value(2));
        user.postCsv("/api/import/sheet?dryRun=false", csv).andExpect(status().isBadRequest());
    }

    @Test
    void importedRowsBelongOnlyToTheImporter() throws Exception {
        user.postCsv("/api/import/sheet?dryRun=false", VALID).andExpect(status().isOk());

        Api.User other = new Api(mvc).newUser();
        other.get("/api/transactions").andExpect(jsonPath("$.totalItems").value(0));
        // Same file for another user: imported for them too, not treated as duplicates.
        other.postCsv("/api/import/sheet", VALID)
                .andExpect(jsonPath("$.transactions").value(6))
                .andExpect(jsonPath(
                        "$.newAccounts", containsInAnyOrder("Revolut - Principale", "Trade Republic", "Contanti")));
    }

    /**
     * PAC purchases are logged in the E/U tab and again as trades in "Log Transazioni": they are left out here, even
     * the ones the sheet left without an account, so the trade import books them once.
     */
    @Test
    void chosenCategoriesAreLeftOutBeforeTheyAreChecked() throws Exception {
        String pac = """
                06/12/2026 09.00.00,03/12/2026,📈 Investimenti PAC,,,,,"0,00","300,00",,Revolut - Principale,,,,,
                07/12/2026 09.00.00,04/12/2026,📈 Investimenti PAC,,,,,"0,00","300,00",,,,,,,
                08/12/2026 09.00.00,05/12/2026,📈 Investimenti,,,,PAC,"0,00","150,00",,,,,,,
                """;
        String csv = VALID + pac;

        // Without skipping, the rows with no account are errors.
        user.postCsv("/api/import/sheet", csv)
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.skipped").value(0))
                .andExpect(jsonPath("$.categories[?(@.label == '📈 Investimenti PAC')].rows", contains(2)))
                .andExpect(jsonPath("$.categories[?(@.label == '📈 Investimenti › PAC')].rows", contains(1)))
                .andExpect(jsonPath("$.categories[?(@.label == '📈 Investimenti')].rows", contains(2)));

        // Labels match without the emoji and in any case; a subcategory leaves only its own rows out.
        user.postCsv(
                        "/api/import/sheet?dryRun=false&skipCategory=investimenti pac&skipCategory=Investimenti › PAC",
                        csv)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skipped").value(3))
                .andExpect(jsonPath("$.rowsRead").value(9))
                .andExpect(jsonPath("$.transactions").value(6))
                .andExpect(jsonPath("$.errors", hasSize(0)))
                .andExpect(jsonPath("$.newCategories", not(hasItem("📈 Investimenti PAC"))));

        user.get("/api/transactions").andExpect(jsonPath("$.totalItems").value(6));
        // The ETF transfer of the same top category was kept.
        user.get("/api/transactions?kind=TRANSFER")
                .andExpect(jsonPath("$.totalItems").value(1));
        List<Map<String, Object>> accounts = read(user.get("/api/accounts"), "$");
        assertThat(accounts)
                .extracting(a -> a.get("name") + " " + a.get("balance"))
                .contains("Revolut - Principale 1594.35");
    }

    private static Object accountId(List<Map<String, Object>> accounts, String name) {
        return accounts.stream()
                .filter(a -> name.equals(a.get("name")))
                .findFirst()
                .orElseThrow()
                .get("id");
    }
}
