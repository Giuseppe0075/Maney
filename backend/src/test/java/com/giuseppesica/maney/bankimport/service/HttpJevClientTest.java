package com.giuseppesica.maney.bankimport.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.giuseppesica.maney.config.ManeyProperties;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.response.DefaultResponseCreator;
import org.springframework.web.client.RestClient;

/** The HTTP side (OpenRouter's decisions endpoint) against a mock server: no real network calls. */
class HttpJevClientTest {

    private static final String URL = "https://openrouter.test/api/alpha/decisions";
    private static final String ANSWER = """
            {"id":"gen-123","provider":"TypeSafe","model":"typesafe/jev-1.14.0",
             "answers":{
               "category":{"type":"choice","choice":"Spesa","confidence":0.7,
                           "probabilities":{"Spesa":0.8,"Abbonamenti":0.15,"Regali":0.05}},
               "fits":{"type":"noul","noul":0.98}},
             "usage":{"input_tokens":120,"output_tokens":12,"cost":0.00001}}""";

    private final ManeyProperties.Jev settings = new ManeyProperties.Jev(
            "test-key", URL, "~typesafe/jev-latest", Duration.ofSeconds(20), 6, Duration.ofSeconds(90));
    private final RestClient.Builder builder = HttpJevClient.configure(RestClient.builder(), settings);
    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();
    private final List<Duration> waits = new ArrayList<>();
    private final HttpJevClient client = new HttpJevClient(builder.build(), settings, waits::add);

    private static JevRequest request() {
        Map<String, Object> criteria = new LinkedHashMap<>();
        criteria.put("Abbonamenti", Map.of("what", "streaming and app subscriptions", "examples", List.of("Spotify")));
        criteria.put("Spesa", Map.of("examples", List.of("Esselunga", "Coop")));
        criteria.put("Regali", null);
        return JevQuestions.request(
                "~typesafe/jev-latest",
                new JevQuestions.Row(
                        "PAYPAL *NETFLIX.COM", "Netflix", new BigDecimal("-12.9900"), "EUR", TransactionKind.EXPENSE),
                new JevQuestions.Options(Map.of("Abbonamenti", 1L, "Spesa", 2L, "Regali", 3L), criteria));
    }

    private static DefaultResponseCreator error(int status, String message) {
        return withStatus(HttpStatusCode.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"error":{"code":%d,"message":"%s","openrouter_metadata":{}},"user_id":"u1"}""".formatted(status, message));
    }

    private void expectFailure(JevException.Kind kind, String message) {
        assertThatThrownBy(() -> client.ask(request()))
                .isInstanceOfSatisfying(
                        JevException.class, e -> assertThat(e.kind()).isEqualTo(kind))
                .hasMessage(message);
        server.verify();
    }

    @Test
    void sendsTheRequestWithTheKeyAndReadsTheAnswers() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-key"))
                .andExpect(header("X-Title", "Maney"))
                .andExpect(header(HttpHeaders.USER_AGENT, "Maney (personal finance app)"))
                .andExpect(header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(content().json("""
                        {"model":"~typesafe/jev-latest",
                         "state":{"transaction":{"description":"PAYPAL *NETFLIX.COM","counterparty":"Netflix",
                                                 "amount":"12.99 EUR","direction":"money out"}},
                         "questions":{
                           "category":{"type":"choice",
                                       "instructions":"Which of my categories does `transaction` belong to?",
                                       "criteria":{
                                         "Abbonamenti":{"what":"streaming and app subscriptions","examples":["Spotify"]},
                                         "Spesa":{"examples":["Esselunga","Coop"]},
                                         "Regali":null}},
                           "fits":{"type":"noul",
                                   "instructions":{
                                     "question":"Does `transaction` belong to one of my categories?",
                                     "my_categories":{
                                       "Abbonamenti":{"what":"streaming and app subscriptions","examples":["Spotify"]},
                                       "Spesa":{"examples":["Esselunga","Coop"]},
                                       "Regali":null}},
                                   "criteria":{
                                     "true":"One of my categories is for this kind of spending or income",
                                     "false":"None of my categories is for this kind of spending or income"}}}}""", JsonCompareMode.STRICT))
                .andRespond(withSuccess(ANSWER, MediaType.APPLICATION_JSON));

        JevAnswer answer = client.ask(request());

        server.verify();
        assertThat(answer.model()).isEqualTo("typesafe/jev-1.14.0");
        JevAnswer.Result category = answer.answers().get("category");
        assertThat(category.type()).isEqualTo("choice");
        assertThat(category.choice()).isEqualTo("Spesa");
        assertThat(category.probabilities()).isEqualTo(Map.of("Spesa", 0.8, "Abbonamenti", 0.15, "Regali", 0.05));
        assertThat(category.noul()).isNull();
        assertThat(answer.answers().get("fits").type()).isEqualTo("noul");
        assertThat(answer.answers().get("fits").noul()).isEqualTo(0.98);
        assertThat(waits).isEmpty();
    }

    @Test
    void aRefusalIsReadAsARefusalWithoutNumbers() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"model":"typesafe/jev-1.14.0",
                 "answers":{"category":{"type":"refusal","choice":"Spesa","probabilities":{"Spesa":1.0}},
                            "fits":{"type":"noul","noul":0.9}}}""", MediaType.APPLICATION_JSON));

        JevAnswer answer = client.ask(request());

        JevAnswer.Result category = answer.answers().get("category");
        assertThat(category.type()).isEqualTo("refusal");
        assertThat(category.choice()).isNull();
        assertThat(category.probabilities()).isEmpty();
        // So the row fails instead of reading a guess.
        assertThatThrownBy(() -> JevQuestions.read(answer, options()))
                .isInstanceOf(JevException.class)
                .hasMessage("Jev did not answer the question");
    }

    private static JevQuestions.Options options() {
        return new JevQuestions.Options(Map.of("Spesa", 2L), Map.of());
    }

    @Test
    void aRefusedKeyIsUnauthorized() {
        server.expect(requestTo(URL)).andRespond(error(401, "No auth credentials found"));

        expectFailure(JevException.Kind.UNAUTHORIZED, "OpenRouter refused the API key");
    }

    @Test
    void noCreditsStopsTheCall() {
        server.expect(requestTo(URL)).andRespond(error(402, "Insufficient credits"));

        expectFailure(JevException.Kind.REFUSED, "OpenRouter: not enough credits");
        assertThat(waits).isEmpty();
    }

    @Test
    void aSpendLimitStopsTheCall() {
        server.expect(requestTo(URL)).andRespond(error(403, "Key limit exceeded"));

        expectFailure(JevException.Kind.REFUSED, "OpenRouter refused the request (spend limit or key disabled)");
    }

    @Test
    void aModelOpenRouterDoesNotServeStopsTheCall() {
        server.expect(requestTo(URL)).andRespond(error(404, "No endpoints found"));

        expectFailure(JevException.Kind.REFUSED, "OpenRouter cannot serve the model ~typesafe/jev-latest");
    }

    @Test
    void aTooLargeRequestStopsTheCall() {
        server.expect(requestTo(URL)).andRespond(error(413, "Payload too large"));

        expectFailure(JevException.Kind.REFUSED, "The request to Jev is too large");
    }

    @Test
    void aRateLimitIsRetriedOnceAfterRetryAfter() {
        server.expect(requestTo(URL)).andRespond(error(429, "Rate limited").header(HttpHeaders.RETRY_AFTER, "2"));
        server.expect(requestTo(URL)).andRespond(withSuccess(ANSWER, MediaType.APPLICATION_JSON));

        JevAnswer answer = client.ask(request());

        server.verify();
        assertThat(answer.answers().get("category").choice()).isEqualTo("Spesa");
        assertThat(waits).containsExactly(Duration.ofSeconds(2));
    }

    @Test
    void aRateLimitTwiceInARowIsRateLimited() {
        server.expect(requestTo(URL)).andRespond(error(429, "Rate limited"));
        server.expect(requestTo(URL)).andRespond(error(429, "Rate limited"));

        expectFailure(JevException.Kind.RATE_LIMITED, "Jev is busy: try again in a minute");
        assertThat(waits).containsExactly(Duration.ofSeconds(1));
    }

    @Test
    void anOverloadedJevIsRetriedOnceThenBusyAndTheWaitIsCapped() {
        server.expect(requestTo(URL)).andRespond(error(529, "Overloaded").header(HttpHeaders.RETRY_AFTER, "60"));
        server.expect(requestTo(URL)).andRespond(error(503, "Unavailable"));

        expectFailure(JevException.Kind.ERROR, "Jev is busy: try again in a minute");
        assertThat(waits).containsExactly(Duration.ofSeconds(5));
    }

    @Test
    void aServerErrorIsRetriedOnce() {
        server.expect(requestTo(URL)).andRespond(error(500, "Internal error"));
        server.expect(requestTo(URL)).andRespond(withSuccess(ANSWER, MediaType.APPLICATION_JSON));

        assertThat(client.ask(request()).answers()).containsKeys("category", "fits");
        server.verify();
    }

    @Test
    void aBadRequestIsAnErrorWithItsStatus() {
        server.expect(requestTo(URL)).andRespond(error(400, "Invalid question"));

        expectFailure(JevException.Kind.ERROR, "Jev returned an error (HTTP 400)");
        assertThat(waits).isEmpty();
    }

    @Test
    void aGatewayTimeoutIsATimeout() {
        server.expect(requestTo(URL)).andRespond(error(524, "Timeout"));

        expectFailure(JevException.Kind.TIMEOUT, "Jev did not answer in time");
    }

    @Test
    void aReadTimeoutIsATimeout() {
        server.expect(requestTo(URL)).andRespond(withException(new SocketTimeoutException("Read timed out")));

        expectFailure(JevException.Kind.TIMEOUT, "Jev did not answer in time");
    }

    @Test
    void anUnreadableAnswerIsAnError() {
        server.expect(requestTo(URL)).andRespond(withSuccess("<html>oops</html>", MediaType.TEXT_HTML));

        expectFailure(JevException.Kind.ERROR, "Jev returned an answer Maney could not read");
    }

    @Test
    void theErrorCodeIsReadForTheWarning() {
        assertThat(HttpJevClient.errorCode("{\"error\":{\"code\":402,\"message\":\"Insufficient credits\"}}"))
                .isEqualTo("402");
        assertThat(HttpJevClient.errorCode("Bad gateway")).isNull();
        assertThat(HttpJevClient.errorCode(null)).isNull();
    }

    @Test
    void theLoggedErrorIsOpenRoutersMessageCut() {
        assertThat(HttpJevClient.errorMessage("{\"error\":{\"code\":402,\"message\":\"Insufficient credits\"}}"))
                .isEqualTo("Insufficient credits");
        assertThat(HttpJevClient.errorMessage("{\"error\":{\"code\":400,\"message\":\"" + "x".repeat(300) + "\"}}"))
                .isEqualTo("x".repeat(200) + "...");
        assertThat(HttpJevClient.errorMessage("Bad gateway")).isEqualTo("Bad gateway");
    }

    @Test
    void retryAfterIsReadInSecondsAndCapped() {
        assertThat(HttpJevClient.retryWait(null)).isEqualTo(Duration.ofSeconds(1));
        assertThat(HttpJevClient.retryWait("3")).isEqualTo(Duration.ofSeconds(3));
        assertThat(HttpJevClient.retryWait("120")).isEqualTo(Duration.ofSeconds(5));
        assertThat(HttpJevClient.retryWait("Wed, 21 Oct 2026 07:28:00 GMT")).isEqualTo(Duration.ofSeconds(1));
    }
}
