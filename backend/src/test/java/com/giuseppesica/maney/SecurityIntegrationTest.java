package com.giuseppesica.maney;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.giuseppesica.maney.support.PostgresTestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * End-to-end checks of authentication, CSRF, registration and ownership rules,
 * through the real security filter chain and a real Postgres.
 */
@SpringBootTest(
        properties = {
            "maney.registration.allowed-emails=alice@maney.test,bob@maney.test,carol@maney.test,dave@maney.test,erin@maney.test,frank@maney.test,alice2@maney.test,bob-session@maney.test",
            "maney.login.max-failed-attempts=3"
        })
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfiguration.class)
class SecurityIntegrationTest {

    private static final String PASSWORD = "a-long-password";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private void register(String email) throws Exception {
        mockMvc.perform(post("/api/user/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","email":"%s","password":"%s"}""".formatted(email.substring(0, email.indexOf('@')), email, PASSWORD)))
                .andExpect(status().isCreated());
    }

    /** Logs in an already registered user and returns its session cookie (sessions live in Postgres). */
    private Cookie login(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}""".formatted(email, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn();
        Cookie session = result.getResponse().getCookie("SESSION");
        assertThat(session).as("SESSION cookie from the login").isNotNull();
        return session;
    }

    /**
     * Adds a CSRF token exactly like the frontend does: read the XSRF-TOKEN cookie from {@code /api/csrf}
     * and echo it in the X-XSRF-TOKEN header. (Spring Security Test's {@code csrf()} is deliberately not used:
     * it wraps the token repository of the shared context and would hide cookie-handling bugs.)
     */
    private RequestPostProcessor xsrf() throws Exception {
        Cookie token =
                mockMvc.perform(get("/api/csrf")).andReturn().getResponse().getCookie("XSRF-TOKEN");
        assertThat(token).as("XSRF-TOKEN cookie from /api/csrf").isNotNull();
        return request -> {
            Cookie[] existing = request.getCookies() == null ? new Cookie[0] : request.getCookies();
            Cookie[] cookies = Arrays.copyOf(existing, existing.length + 1);
            cookies[existing.length] = token;
            request.setCookies(cookies);
            request.addHeader("X-XSRF-TOKEN", token.getValue());
            return request;
        };
    }

    private static String loginJson(String email, String password) {
        return """
                {"email":"%s","password":"%s"}""".formatted(email, password);
    }

    @Test
    void registrationIsLimitedToTheAllowList() throws Exception {
        mockMvc.perform(post("/api/user/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"mallory","email":"mallory@evil.test","password":"%s"}""".formatted(PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"))
                .andExpect(jsonPath("$.detail").value("Registration is closed"));
    }

    @Test
    void loginRotatesTheSessionAndLogoutEndsIt() throws Exception {
        register("alice@maney.test");

        Cookie first = login("alice@maney.test");
        MvcResult loginResult = mockMvc.perform(post("/api/user/login")
                        .cookie(first)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("ALICE@maney.test", PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("alice@maney.test"))
                .andReturn();
        Cookie session = loginResult.getResponse().getCookie("SESSION");
        assertThat(session).isNotNull();
        assertThat(session.getValue()).as("session id must change at login").isNotEqualTo(first.getValue());
        mockMvc.perform(get("/api/user/me").cookie(first)).andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/user/me").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("alice@maney.test"));

        // Logout needs a CSRF token.
        mockMvc.perform(post("/api/user/logout").cookie(session)).andExpect(status().isForbidden());
        MvcResult logout = mockMvc.perform(
                        post("/api/user/logout").cookie(session).with(xsrf()))
                .andExpect(status().isNoContent())
                .andReturn();
        assertThat(logout.getResponse().getCookie("SESSION").getMaxAge()).isZero();

        mockMvc.perform(get("/api/user/me").cookie(session)).andExpect(status().isUnauthorized());
        assertThat(sessionsOf("alice@maney.test")).isZero();
    }

    @Test
    void theLoginHasNoTimeoutAndLivesInTheDatabase() throws Exception {
        register("bob-session@maney.test");
        Cookie session = login("bob-session@maney.test");

        long tenYears = Duration.ofDays(3650).toSeconds();
        assertThat(session.getMaxAge()).as("cookie lifetime").isEqualTo(tenYears);
        assertThat(session.isHttpOnly()).isTrue();
        assertThat(jdbc.queryForObject(
                        "select max_inactive_interval from spring_session where principal_name = ?",
                        Integer.class,
                        "bob-session@maney.test"))
                .as("idle timeout, seconds")
                .isEqualTo((int) tenYears);

        // The login is the row, not the server's memory: it survives a restart, and removing it ends the login.
        mockMvc.perform(get("/api/user/me").cookie(session)).andExpect(status().isOk());
        jdbc.update("delete from spring_session where principal_name = ?", "bob-session@maney.test");
        mockMvc.perform(get("/api/user/me").cookie(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void refusedCallsStoreNoSession() throws Exception {
        int before = jdbc.queryForObject("select count(*) from spring_session", Integer.class);
        mockMvc.perform(get("/api/user/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/accounts")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("nobody@maney.test", PASSWORD)))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("select count(*) from spring_session", Integer.class))
                .isEqualTo(before);
    }

    private int sessionsOf(String email) {
        return jdbc.queryForObject(
                "select count(*) from spring_session where principal_name = ?", Integer.class, email);
    }

    @Test
    void apiRequiresLoginAndReturnsAProblem() throws Exception {
        mockMvc.perform(get("/api/user/portfolio"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void wrongPasswordAndUnknownEmailLookTheSameAndRepeatedFailuresLockTheEmail() throws Exception {
        register("bob@maney.test");

        mockMvc.perform(post("/api/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("nobody@maney.test", PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password"));

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/user/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(loginJson("bob@maney.test", "wrong-password")))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Invalid email or password"));
        }
        mockMvc.perform(post("/api/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("bob@maney.test", PASSWORD)))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void csrfCookieFromApiCsrfIsAcceptedInTheHeader() throws Exception {
        register("carol@maney.test");
        Cookie session = login("carol@maney.test");

        MvcResult csrfResult = mockMvc.perform(get("/api/csrf").cookie(session))
                .andExpect(status().isOk())
                .andReturn();
        Cookie xsrfCookie = csrfResult.getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrfCookie).isNotNull();

        String category = """
                {"name":"Spesa extra"}""";
        mockMvc.perform(post("/api/categories")
                        .cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(category))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/categories")
                        .cookie(session)
                        .cookie(xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(category))
                .andExpect(status().isCreated());
    }

    @Test
    void aUserCannotNestACategoryUnderSomeoneElsesCategory() throws Exception {
        register("dave@maney.test");
        Cookie dave = login("dave@maney.test");
        String daveCategory = mockMvc.perform(post("/api/categories")
                        .cookie(dave)
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Casa al mare"}"""))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        long daveCategoryId = Long.parseLong(daveCategory.replaceAll(".*\"id\":(\\d+).*", "$1"));

        // Erin tries to attach her category under Dave's.
        register("erin@maney.test");
        Cookie attacker = login("erin@maney.test");
        mockMvc.perform(post("/api/categories")
                        .cookie(attacker)
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Sneaky","parentId":%d}""".formatted(daveCategoryId)))
                .andExpect(status().isNotFound());

        // And a category cannot become its own parent.
        mockMvc.perform(put("/api/categories/" + daveCategoryId)
                        .cookie(dave)
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Casa al mare","parentId":%d}""".formatted(daveCategoryId)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void malformedJsonIsABadRequestNotAServerError() throws Exception {
        mockMvc.perform(post("/api/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void securityHeadersAreSent() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void registeringTheSameEmailTwiceIsAConflict() throws Exception {
        register("frank@maney.test");
        mockMvc.perform(post("/api/user/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"frank2","email":"FRANK@maney.test","password":"%s"}""".formatted(PASSWORD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_EMAIL"));
    }

    @Test
    void clientSideRoutesFallBackToIndexHtmlButUnknownApiPathsDoNot() throws Exception {
        mockMvc.perform(get("/portfolio/accounts"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Maney test SPA")))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")));
        mockMvc.perform(get("/api/does-not-exist").cookie(login(registerAndReturn("alice2@maney.test"))))
                .andExpect(status().isNotFound());
    }

    private String registerAndReturn(String email) throws Exception {
        register(email);
        return email;
    }
}
