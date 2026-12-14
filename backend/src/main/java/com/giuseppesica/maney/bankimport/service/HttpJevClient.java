package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.config.ManeyProperties;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link JevClient} over HTTP, through OpenRouter's decisions endpoint ({@code maney.jev.url}, POSTed as is) with the
 * key as a bearer token. Connect timeout 5 s, read timeout from the settings. A 429, 500, 502, 503 or 529 is retried
 * once, after {@code Retry-After} (at most 5 s) or 1 s.
 *
 * <p>Errors: 401 refused key, 402 no credits, 403 spend limit or disabled key, 404 model not served, 413 request too
 * large all stop the call; 429 is "busy"; 524 is a timeout; any other 5xx is "busy", any other status an error. The
 * status and OpenRouter's error code are logged at WARN, its message (which may echo the request) only at DEBUG; none
 * of it is shown to the user.
 */
public class HttpJevClient implements JevClient {

    static final String USER_AGENT = "Maney (personal finance app)";
    /** OpenRouter's attribution header. */
    static final String TITLE_HEADER = "X-Title";

    static final String TITLE = "Maney";
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration DEFAULT_RETRY_WAIT = Duration.ofSeconds(1);
    static final Duration MAX_RETRY_WAIT = Duration.ofSeconds(5);

    static final String BUSY = "Jev is busy: try again in a minute";
    static final String TIMED_OUT = "Jev did not answer in time";

    private static final Set<Integer> RETRIED = Set.of(429, 500, 502, 503, 529);
    private static final int MAX_LOGGED_MESSAGE = 200;

    private static final Logger log = LoggerFactory.getLogger(HttpJevClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** How the client waits before the retry; tests skip the wait. */
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private record Reply(int status, String retryAfter, String body) {}

    private final RestClient http;
    private final URI url;
    private final String model;
    private final Sleeper sleeper;

    HttpJevClient(RestClient http, ManeyProperties.Jev settings, Sleeper sleeper) {
        this.http = http;
        this.url = URI.create(settings.url());
        this.model = settings.model();
        this.sleeper = sleeper;
    }

    public static HttpJevClient create(ManeyProperties.Jev settings) {
        HttpClient client =
                HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(settings.timeout());
        return new HttpJevClient(
                configure(RestClient.builder(), settings)
                        .requestFactory(requestFactory)
                        .build(),
                settings,
                duration -> Thread.sleep(duration.toMillis()));
    }

    /** Headers; shared with tests, which bind a mock server to the builder. */
    static RestClient.Builder configure(RestClient.Builder builder, ManeyProperties.Jev settings) {
        return builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + settings.apiKey())
                .defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT)
                .defaultHeader(TITLE_HEADER, TITLE)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
    }

    @Override
    public JevAnswer ask(JevRequest request) {
        String body;
        try {
            body = JSON.writeValueAsString(request);
        } catch (JacksonException e) {
            throw new JevException(JevException.Kind.ERROR, "Maney could not write the request to Jev", e);
        }
        log.debug("Jev request: {}", body);
        Reply reply = post(body);
        if (RETRIED.contains(reply.status())) {
            try {
                sleeper.sleep(retryWait(reply.retryAfter()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new JevException(JevException.Kind.ERROR, "Interrupted while waiting for Jev", e);
            }
            reply = post(body);
        }
        return read(reply);
    }

    private Reply post(String body) {
        try {
            return http.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body.getBytes(StandardCharsets.UTF_8))
                    .exchange((request, response) -> new Reply(
                            response.getStatusCode().value(),
                            response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER),
                            new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
        } catch (ResourceAccessException e) {
            if (isTimeout(e)) {
                throw new JevException(JevException.Kind.TIMEOUT, TIMED_OUT, e);
            }
            throw new JevException(JevException.Kind.ERROR, "Jev could not be reached", e);
        } catch (RestClientException e) {
            throw new JevException(JevException.Kind.ERROR, "Jev could not be reached", e);
        }
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    /** Seconds in {@code Retry-After} (an HTTP date is not worth parsing here), capped; 1 s without one. */
    static Duration retryWait(String retryAfter) {
        if (retryAfter == null) {
            return DEFAULT_RETRY_WAIT;
        }
        try {
            long seconds = Long.parseLong(retryAfter.trim());
            if (seconds < 0) {
                return DEFAULT_RETRY_WAIT;
            }
            Duration wait = Duration.ofSeconds(seconds);
            return wait.compareTo(MAX_RETRY_WAIT) > 0 ? MAX_RETRY_WAIT : wait;
        } catch (NumberFormatException e) {
            return DEFAULT_RETRY_WAIT;
        }
    }

    private JevAnswer read(Reply reply) {
        int status = reply.status();
        if (status >= 200 && status < 300) {
            try {
                return parse(reply.body());
            } catch (JacksonException | IllegalStateException e) {
                log.warn("Unreadable answer from Jev (HTTP {})", status);
                log.debug("Unreadable answer from Jev: {}", cut(reply.body(), MAX_LOGGED_MESSAGE));
                throw new JevException(JevException.Kind.ERROR, "Jev returned an answer Maney could not read", e);
            }
        }
        // The message may echo the request (the user's transactions): only at DEBUG.
        log.warn("Jev (OpenRouter) returned HTTP {}, error code {}", status, errorCode(reply.body()));
        log.debug("Jev (OpenRouter) error message: {}", errorMessage(reply.body()));
        throw switch (status) {
            case 401 -> new JevException(JevException.Kind.UNAUTHORIZED, "OpenRouter refused the API key");
            case 402 -> new JevException(JevException.Kind.REFUSED, "OpenRouter: not enough credits");
            case 403 ->
                new JevException(
                        JevException.Kind.REFUSED, "OpenRouter refused the request (spend limit or key disabled)");
            case 404 -> new JevException(JevException.Kind.REFUSED, "OpenRouter cannot serve the model " + model);
            case 413 -> new JevException(JevException.Kind.REFUSED, "The request to Jev is too large");
            case 429 -> new JevException(JevException.Kind.RATE_LIMITED, BUSY);
            case 524 -> new JevException(JevException.Kind.TIMEOUT, TIMED_OUT);
            default ->
                status >= 500
                        ? new JevException(JevException.Kind.ERROR, BUSY)
                        : new JevException(JevException.Kind.ERROR, "Jev returned an error (HTTP " + status + ")");
        };
    }

    /** {@code error.code} of an OpenRouter error body, or null. */
    static String errorCode(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode code = JSON.readTree(body).path("error").path("code");
            return code.isNumber() || code.isString() ? code.asString() : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    /** {@code error.message} of an OpenRouter error body, cut for the log; the raw start of the body otherwise. */
    static String errorMessage(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode message = JSON.readTree(body).path("error").path("message");
            if (message.isString()) {
                return cut(message.asString(), MAX_LOGGED_MESSAGE);
            }
        } catch (JacksonException e) {
            // Not JSON: log what came.
        }
        return cut(body, MAX_LOGGED_MESSAGE);
    }

    /**
     * Reads the answers, checking each one's {@code type} before its numbers: a {@code choice} keeps {@code choice}
     * and {@code probabilities}, a {@code noul} keeps {@code noul}, any other type (a refusal) keeps only its type.
     * Unknown fields are ignored.
     */
    static JevAnswer parse(String body) {
        JsonNode root = JSON.readTree(body);
        JsonNode answers = root.path("answers");
        if (!answers.isObject()) {
            throw new IllegalStateException("No answers");
        }
        Map<String, JevAnswer.Result> results = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : answers.properties()) {
            JsonNode answer = entry.getValue();
            String type = answer.path("type").isString() ? answer.path("type").asString() : null;
            String choice = null;
            Map<String, Double> probabilities = Map.of();
            Double noul = null;
            if ("choice".equals(type)) {
                JsonNode c = answer.path("choice");
                choice = c.isString() ? c.asString() : null;
                Map<String, Double> read = new LinkedHashMap<>();
                for (Map.Entry<String, JsonNode> p :
                        answer.path("probabilities").properties()) {
                    if (p.getValue().isNumber()) {
                        read.put(p.getKey(), p.getValue().asDouble());
                    }
                }
                probabilities = read;
            } else if ("noul".equals(type)) {
                JsonNode n = answer.path("noul");
                noul = n.isNumber() ? n.asDouble() : null;
            }
            results.put(entry.getKey(), new JevAnswer.Result(type, choice, probabilities, noul));
        }
        JsonNode model = root.path("model");
        return new JevAnswer(model.isString() ? model.asString() : null, results);
    }

    private static String cut(String text, int max) {
        return text.length() > max ? text.substring(0, max) + "..." : text;
    }
}
