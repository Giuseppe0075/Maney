package com.giuseppesica.maney.bankimport;

import static com.giuseppesica.maney.support.Api.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.Api;
import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import com.giuseppesica.maney.support.TestUsers;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Statements sent from a phone with the upload key: what the key opens, what it doesn't, and whose inbox it fills. */
@SpringBootTest(properties = TestUsers.ALLOW_LIST)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class SharedStatementIntegrationTest {

    private static final String INBOX = "/api/shared-statements";
    private static final String KEY = "/api/upload-key";
    private static final String CSV = "Data,Descrizione,Importo\n2026-11-03,Caffè,-1.20\n";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private Api.User user;

    @BeforeEach
    void newUser() throws Exception {
        user = new Api(mvc).newUser();
    }

    @Test
    void aStatementSentWithTheKeyWaitsForItsOwnerOnly() throws Exception {
        String key = newKey(user);
        Api.User other = new Api(mvc).newUser();

        send(key, CSV.getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated())
                .andExpect(content().string(containsString("Open Maney")))
                .andExpect(cookie().doesNotExist("SESSION"));

        ResultActions inbox = user.get(INBOX).andExpect(jsonPath("$", hasSize(1)));
        int id = read(inbox, "$[0].id");
        byte[] stored = user.get(INBOX + "/" + id + "/content")
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(stored).isEqualTo(CSV.getBytes(StandardCharsets.UTF_8));

        other.get(INBOX).andExpect(jsonPath("$", hasSize(0)));
        other.get(INBOX + "/" + id + "/content").andExpect(status().isNotFound());
        other.delete(INBOX + "/" + id).andExpect(status().isNotFound());

        user.delete(INBOX + "/" + id).andExpect(status().isNoContent());
        user.get(INBOX).andExpect(jsonPath("$", hasSize(0)));
        user.delete(INBOX + "/" + id).andExpect(status().isNotFound());
    }

    @Test
    void theKeyOpensNothingButTheUpload() throws Exception {
        String key = newKey(user);
        send(key, CSV.getBytes(StandardCharsets.UTF_8)).andExpect(status().isCreated());
        int id = read(user.get(INBOX), "$[0].id");

        for (String path : new String[] {INBOX, INBOX + "/" + id + "/content", KEY, "/api/accounts", "/api/user/me"}) {
            mvc.perform(get(path).header("Authorization", "Bearer " + key)).andExpect(status().isUnauthorized());
        }
        // Without a CSRF token or a login the other calls are refused too.
        mvc.perform(delete(INBOX + "/" + id).header("Authorization", "Bearer " + key))
                .andExpect(status().is4xxClientError());
        mvc.perform(post("/api/bank-imports").header("Authorization", "Bearer " + key))
                .andExpect(status().is4xxClientError());
        user.get(INBOX).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void aLoginIsNotAKeyAndWrongKeysAreRefusedInThePhonesLanguage() throws Exception {
        newKey(user);

        // The session alone does not authorise the upload: that is why it needs no CSRF token.
        user.post(INBOX, "{}").andExpect(status().isUnauthorized());
        mvc.perform(post(INBOX).content(CSV)).andExpect(status().isUnauthorized());
        send("maney_wrong", CSV.getBytes(StandardCharsets.UTF_8)).andExpect(status().isUnauthorized());
        mvc.perform(post(INBOX)
                        .header("Authorization", "Bearer maney_wrong")
                        .locale(Locale.ITALY)
                        .content(CSV))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(containsString("La chiave non è valida")));
        user.get(INBOX).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void aNewKeyReplacesTheOldOneAndRevokingStopsBoth() throws Exception {
        user.get(KEY).andExpect(jsonPath("$.active").value(false));
        String first = newKey(user);
        String second = newKey(user);
        user.get(KEY)
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.lastUsedAt").isEmpty())
                .andExpect(jsonPath("$.key").doesNotExist());

        send(first, CSV.getBytes(StandardCharsets.UTF_8)).andExpect(status().isUnauthorized());
        send(second, CSV.getBytes(StandardCharsets.UTF_8)).andExpect(status().isCreated());
        user.get(KEY).andExpect(jsonPath("$.lastUsedAt").isNotEmpty());

        user.delete(KEY).andExpect(status().isNoContent());
        user.delete(KEY).andExpect(status().isNoContent());
        send(second, CSV.getBytes(StandardCharsets.UTF_8)).andExpect(status().isUnauthorized());
        // The database never holds the key itself.
        assertThat(jdbc.queryForObject("select count(*) from upload_key where key_hash like 'maney%'", Integer.class))
                .isZero();
    }

    @Test
    void filesThatCannotBeAStatementAreRefused() throws Exception {
        String key = newKey(user);

        send(key, new byte[0])
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The file is empty."));
        send(key, new byte[5 * 1024 * 1024 + 1])
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The file is over 5 MB."));
        send(key, "%PDF-1.7 ...".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("not a CSV")));
        send(key, new byte[] {'P', 'K', 3, 4, 0, 0}).andExpect(status().isBadRequest());
        user.get(INBOX).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void onlyTheLatestTenAreKeptAndOldOnesExpire() throws Exception {
        String key = newKey(user);
        for (int i = 0; i < 11; i++) {
            send(key, ("Data,Importo\n2026-11-03," + i + "\n").getBytes(StandardCharsets.UTF_8))
                    .andExpect(status().isCreated());
        }
        ResultActions inbox = user.get(INBOX).andExpect(jsonPath("$", hasSize(10)));
        int newest = read(inbox, "$[0].id");
        int oldest = read(inbox, "$[9].id");
        user.get(INBOX + "/" + newest + "/content").andExpect(content().string(containsString(",10")));
        user.get(INBOX + "/" + oldest + "/content").andExpect(content().string(containsString(",1")));

        jdbc.update("update shared_statement set received_at = received_at - interval '8 days' where id = ?", (long)
                oldest);
        user.get(INBOX + "/" + oldest + "/content").andExpect(status().isNotFound());
        user.get(INBOX).andExpect(jsonPath("$", hasSize(9)));
        assertThat(jdbc.queryForObject(
                        "select count(*) from shared_statement where id = ?", Integer.class, (long) oldest))
                .isZero();
    }

    private static String newKey(Api.User owner) throws Exception {
        String key = read(owner.post(KEY, "{}").andExpect(status().isCreated()), "$.key");
        assertThat(key).startsWith("maney_").hasSize(49);
        return key;
    }

    private ResultActions send(String key, byte[] file) throws Exception {
        return mvc.perform(post(INBOX)
                .header("Authorization", "Bearer " + key)
                .locale(Locale.ENGLISH)
                .content(file));
    }
}
