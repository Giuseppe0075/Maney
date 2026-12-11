package com.giuseppesica.maney.bankimport;

import static com.giuseppesica.maney.support.Api.id;
import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * A 2000-row statement, uploaded, committed and uploaded again, for a user with a long history and some rules. Upload
 * times are logged; the bound is about ten times what the upload takes on a laptop, so it only catches a per-row query
 * or another regression of that size.
 */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class BankImportPerformanceIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(BankImportPerformanceIntegrationTest.class);

    private static final Duration UPLOAD_BOUND = Duration.ofSeconds(3);
    private static final int ROWS = 2000;
    private static final int HISTORY = 5000;
    private static final String HEADER =
            "Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance\n";
    private static final String[] MERCHANTS = {
        "Esselunga",
        "Amazon.it*AB12CD",
        "Bar Centrale",
        "Ristorante Da Mario",
        "Edicola",
        "Coop",
        "Lidl",
        "Netflix",
        "Spotify",
        "Uber *Trip",
        "Trenitalia",
        "Italo",
        "Farmacia Comunale",
        "Decathlon",
        "Ikea",
        "Zara",
        "Carrefour",
        "Conad",
        "Eataly",
        "Feltrinelli",
        "Mediaworld",
        "Unieuro",
        "Autogrill",
        "Eni Station",
    };

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aLargeStatementUploadsAndReuploadsQuickly() throws Exception {
        Api.User user = new Api(mvc).newUser();
        long revolut = account(user, "Revolut", "CHECKING");
        long cash = account(user, "Contanti", "CASH");
        long userId = jdbc.queryForObject("select user_id from account where id = ?", Long.class, revolut);
        List<Long> categories = jdbc.queryForList("select id from category where user_id = ?", Long.class, userId);
        seedHistory(userId, cash, categories);
        for (int i = 0; i < 10; i++) {
            user.post("/api/category-rules", """
                            {"pattern":"nomatch %s","match":"CONTAINS","categoryId":%d}""".formatted(letters(i), categories.get(i)))
                    .andExpect(status().isCreated());
            user.post("/api/category-rules", """
                            {"pattern":"^zz%d.*foo$","match":"REGEX","categoryId":%d}""".formatted(i, categories.get(i)))
                    .andExpect(status().isCreated());
        }
        String file = statement();

        ResultActions first = timedUpload(user, revolut, file, "new")
                .andExpect(jsonPath("$.counts.pending").value(ROWS))
                .andExpect(jsonPath("$.rows.length()").value(ROWS));
        long importId = id(first);
        List<Number> ids = read(first, "$.rows[*].id");
        StringJoiner reviews = new StringJoiner(",", "{\"rows\":[", "]}");
        ids.forEach(rowId -> reviews.add("""
                {"rowId":%d,"status":"ACCEPTED","kind":"EXPENSE"}""".formatted(rowId.longValue())));
        user.patch("/api/bank-imports/" + importId + "/rows", reviews.toString())
                .andExpect(status().isOk());
        user.post("/api/bank-imports/" + importId + "/commit", "").andExpect(status().isOk());

        timedUpload(user, revolut, file, "all duplicates")
                .andExpect(jsonPath("$.counts.duplicates").value(ROWS))
                .andExpect(jsonPath("$.rows[0].duplicateOf").exists());
    }

    private ResultActions timedUpload(Api.User user, long accountId, String file, String label) throws Exception {
        long start = System.nanoTime();
        ResultActions result = user.postCsv("/api/bank-imports?preset=REVOLUT&accountId=" + accountId, file)
                .andExpect(status().isCreated());
        Duration took = Duration.ofNanos(System.nanoTime() - start);
        log.info("Upload of {} rows ({}) took {} ms", ROWS, label, took.toMillis());
        assertThat(took).as("upload of %d rows (%s)", ROWS, label).isLessThan(UPLOAD_BOUND);
        return result;
    }

    private long account(Api.User user, String name, String type) throws Exception {
        return id(user.post("/api/accounts", """
                {"name":"%s","type":"%s","currency":"EUR"}""".formatted(name, type)).andExpect(status().isCreated()));
    }

    /** Categorized expenses with distinct notes, like a sheet import: what history suggestions scan. */
    private void seedHistory(long userId, long accountId, List<Long> categories) {
        List<Object[]> transactions = new ArrayList<>();
        for (int i = 0; i < HISTORY; i++) {
            transactions.add(new Object[] {
                userId,
                LocalDate.of(2020, 1, 1).plusDays(i % 1800),
                categories.get(i % categories.size()),
                "Spesa " + MERCHANTS[i % MERCHANTS.length] + " " + letters(i)
            });
        }
        jdbc.batchUpdate(
                "insert into ledger_transaction (user_id, occurred_on, kind, category_id, note, counted, created_at,"
                        + " updated_at) values (?, ?, 'EXPENSE', ?, ?, true, now(), now())",
                transactions);
        jdbc.update(
                "insert into posting (transaction_id, account_id, amount, currency)"
                        + " select id, ?, -10, 'EUR' from ledger_transaction where user_id = ?",
                accountId,
                userId);
    }

    private static String statement() {
        StringBuilder csv = new StringBuilder(HEADER);
        LocalDate start = LocalDate.of(2025, 1, 1);
        for (int i = 0; i < ROWS; i++) {
            LocalDate date = start.plusDays(i / 5);
            String description = MERCHANTS[i % MERCHANTS.length] + " " + letters(i * 7 + 3);
            csv.append("CARD_PAYMENT,Current,%s 10:00:00,%s 10:00:01,%s,-%d.%02d,0.00,EUR,COMPLETED,100.00\n"
                    .formatted(date, date, description, 1 + i % 90, i % 100));
        }
        return csv.toString();
    }

    /** A word made of letters only, so normalized texts stay distinct. */
    private static String letters(int n) {
        StringBuilder word = new StringBuilder();
        do {
            word.append((char) ('a' + n % 26));
            n /= 26;
        } while (n > 0);
        return word.toString();
    }
}
