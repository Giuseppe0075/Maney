package com.giuseppesica.maney.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Calls the API like the frontend does: as a logged-in user, with the CSRF cookie echoed in the X-XSRF-TOKEN header.
 * Use with {@link TestUsers#ALLOW_LIST}; every {@link #newUser()} is a fresh account.
 */
public final class Api {

    private static final AtomicInteger NEXT_USER = new AtomicInteger();
    private static final String PASSWORD = "a-long-password";

    private final MockMvc mvc;

    public Api(MockMvc mvc) {
        this.mvc = mvc;
    }

    public User newUser() throws Exception {
        int n = NEXT_USER.incrementAndGet();
        assertThat(n).as("add more emails to TestUsers").isLessThanOrEqualTo(TestUsers.COUNT);
        return newUser("user" + n + "@maney.test");
    }

    /** Registers and logs in this email, which the test's properties must allow. */
    public User newUser(String email) throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/api/user/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","email":"%s","password":"%s"}""".formatted(email.substring(0, email.indexOf('@')), email, PASSWORD)))
                .andExpect(status().isCreated());
        // Sessions live in Postgres (Spring Session): the login is the SESSION cookie, as in the browser.
        Cookie session = mvc.perform(MockMvcRequestBuilders.post("/api/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}""".formatted(email, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getCookie("SESSION");
        assertThat(session).as("SESSION cookie from the login").isNotNull();
        return new User(session);
    }

    /** Reads a value from a JSON response, e.g. {@code read(result, "$.id")}. */
    public static <T> T read(ResultActions result, String path) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), path);
    }

    public static long id(ResultActions result) throws Exception {
        return ((Number) read(result, "$.id")).longValue();
    }

    public final class User {

        private final Cookie session;

        private User(Cookie session) {
            this.session = session;
        }

        public ResultActions get(String path) throws Exception {
            return mvc.perform(MockMvcRequestBuilders.get(path).cookie(session));
        }

        public ResultActions post(String path, String json) throws Exception {
            return send(MockMvcRequestBuilders.post(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json));
        }

        public ResultActions put(String path, String json) throws Exception {
            return send(MockMvcRequestBuilders.put(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json));
        }

        public ResultActions patch(String path, String json) throws Exception {
            return send(MockMvcRequestBuilders.patch(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json));
        }

        public ResultActions delete(String path) throws Exception {
            return send(MockMvcRequestBuilders.delete(path));
        }

        /**
         * Adds an instrument already in Maney to the user's list by its ISIN (no resolution happens), with the tax rate
         * and treatment, or their defaults when null.
         */
        public ResultActions addInstrument(String isin, String taxRate, String taxTreatment) throws Exception {
            return post(
                            "/api/instruments",
                            "{\"isin\":\"%s\"%s%s}"
                                    .formatted(
                                            isin,
                                            taxRate == null ? "" : ",\"taxRate\":" + taxRate,
                                            taxTreatment == null ? "" : ",\"taxTreatment\":\"" + taxTreatment + "\""))
                    .andExpect(status().isCreated());
        }

        public ResultActions addInstrument(String isin) throws Exception {
            return addInstrument(isin, null, null);
        }

        /** Adds an instrument already in Maney to the user's list, unless it is there already (then nothing changes). */
        public void linkInstrument(String isin) throws Exception {
            int status = post("/api/instruments", "{\"isin\":\"%s\"}".formatted(isin))
                    .andReturn()
                    .getResponse()
                    .getStatus();
            assertThat(status).as("adding " + isin).isIn(201, 409);
        }

        public ResultActions postCsv(String path, String csv) throws Exception {
            return send(
                    MockMvcRequestBuilders.post(path).contentType("text/csv").content(csv));
        }

        private ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
            Cookie token = mvc.perform(MockMvcRequestBuilders.get("/api/csrf"))
                    .andReturn()
                    .getResponse()
                    .getCookie("XSRF-TOKEN");
            assertThat(token).as("XSRF-TOKEN cookie from /api/csrf").isNotNull();
            return mvc.perform(request.cookie(session, token).header("X-XSRF-TOKEN", token.getValue()));
        }
    }
}
