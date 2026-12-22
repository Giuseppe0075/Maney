package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.dto.ValidIsin;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * onvista's public instrument search ({@code api.onvista.de/api/v1/instruments/query}), which needs no key and knows
 * shares and funds worldwide with their ISIN and tickers. Only shares and funds with a valid ISIN are kept.
 */
public class OnvistaSecuritySearch implements SecuritySearch {

    static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String BASE_URL = "https://api.onvista.de";
    private static final int LIMIT = 20;
    private static final int MAX_NAME_LENGTH = 255;
    private static final String USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient http;

    OnvistaSecuritySearch(RestClient http) {
        this.http = http;
    }

    public static OnvistaSecuritySearch create() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(TIMEOUT);
        return new OnvistaSecuritySearch(
                configure(RestClient.builder()).requestFactory(requestFactory).build());
    }

    /** Base URL and headers; shared with tests, which bind a mock server to the builder. */
    static RestClient.Builder configure(RestClient.Builder builder) {
        return builder.baseUrl(BASE_URL)
                .defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
    }

    @Override
    public List<Security> search(String query) {
        String body;
        try {
            body = http.get()
                    .uri(uri -> uri.path("/api/v1/instruments/query")
                            .queryParam("searchValue", query.trim())
                            .queryParam("limit", LIMIT)
                            .build())
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException e) {
            throw new MarketDataUnavailableException("onvista search: " + e.getMessage());
        }
        return parse(body);
    }

    static List<Security> parse(String body) {
        JsonNode list;
        try {
            list = JSON.readTree(body == null ? "" : body).path("list");
        } catch (JacksonException e) {
            throw new MarketDataUnavailableException("onvista search: unreadable answer");
        }
        List<Security> securities = new ArrayList<>();
        for (JsonNode hit : list) {
            Kind kind = switch (text(hit, "entityType")) {
                case "STOCK" -> Kind.STOCK;
                case "FUND" -> Kind.FUND;
                case null, default -> null;
            };
            String isin = text(hit, "isin");
            String name = text(hit, "name");
            if (kind == null || isin == null || name == null) {
                continue;
            }
            isin = isin.toUpperCase(Locale.ROOT);
            if (!ValidIsin.Validator.isValidIsin(isin)) {
                continue;
            }
            securities.add(new Security(
                    isin,
                    name.length() <= MAX_NAME_LENGTH ? name : name.substring(0, MAX_NAME_LENGTH),
                    kind,
                    text(hit, "homeSymbol"),
                    text(hit, "symbol")));
        }
        return securities;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isString()) {
            return null;
        }
        String text = value.asString().trim();
        return text.isEmpty() ? null : text;
    }
}
