package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Yahoo Finance's unofficial JSON API: the v8 chart endpoint for quotes ({@code meta}) and daily history, the v1
 * search endpoint for lookups. Quotes in pence ({@code GBp}/{@code GBX}) are converted to pounds.
 */
public class YahooPriceProvider implements PriceProvider {

    static final String BASE_URL = "https://query1.finance.yahoo.com";
    static final Duration TIMEOUT = Duration.ofSeconds(10);

    // Yahoo answers 429 to clients that do not look like a browser.
    private static final String USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final int PRICE_SCALE = 6;
    private static final Logger log = LoggerFactory.getLogger(YahooPriceProvider.class);

    private final RestClient http;
    private final Clock clock;

    YahooPriceProvider(RestClient http, Clock clock) {
        this.http = http;
        this.clock = clock;
    }

    public static YahooPriceProvider create(Clock clock) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(TIMEOUT);
        return new YahooPriceProvider(
                configure(RestClient.builder()).requestFactory(requestFactory).build(), clock);
    }

    /** Base URL and headers; shared with tests, which bind a mock server to the builder. */
    static RestClient.Builder configure(RestClient.Builder builder) {
        return builder.baseUrl(BASE_URL)
                .defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
    }

    @Override
    public String name() {
        return "yahoo";
    }

    @Override
    public PriceKey key() {
        return PriceKey.SYMBOL;
    }

    @Override
    public Map<String, Quote> latest(Collection<PriceTarget> targets) {
        Map<String, Quote> quotes = new LinkedHashMap<>();
        Set<String> symbols = new LinkedHashSet<>();
        targets.forEach(t -> symbols.add(t.key()));
        for (String symbol : symbols) {
            try {
                quotes.put(symbol, parseQuote(get("/v8/finance/chart/{symbol}?interval=1d&range=1d", symbol), symbol));
            } catch (MarketDataUnavailableException e) {
                log.warn("No quote for {}: {}", symbol, e.getMessage());
            }
        }
        return quotes;
    }

    @Override
    public List<DailyClose> history(String symbol, LocalDate from) {
        long period1 = from.atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        long period2 = clock.instant().getEpochSecond();
        String body = get("/v8/finance/chart/{symbol}?interval=1d&period1={p1}&period2={p2}", symbol, period1, period2);
        return parseHistory(body, symbol, from);
    }

    @Override
    public List<InstrumentCandidate> search(String query) {
        return parseSearch(get("/v1/finance/search?q={q}&quotesCount=10&newsCount=0&listsCount=0", query));
    }

    private String get(String uri, Object... variables) {
        try {
            String body = http.get().uri(uri, variables).retrieve().body(String.class);
            if (body == null) {
                throw new MarketDataUnavailableException("Empty response from Yahoo");
            }
            return body;
        } catch (RestClientException e) {
            throw new MarketDataUnavailableException("Yahoo request failed: " + e.getMessage(), e);
        }
    }

    // --- Parsing: pure functions of the response body, unit-tested against fixtures. ---

    static Quote parseQuote(String body, String symbol) {
        JsonNode meta = chartResult(body, symbol).path("meta");
        BigDecimal price = decimal(meta.path("regularMarketPrice"));
        long time = meta.path("regularMarketTime").asLong(0);
        String currency = text(meta, "currency");
        if (price == null || time <= 0 || currency == null) {
            throw new MarketDataUnavailableException("Incomplete quote for " + symbol);
        }
        requireSupportedCurrency(currency, symbol);
        BigDecimal previousClose = decimal(meta.path("previousClose"));
        if (previousClose == null) {
            previousClose = decimal(meta.path("chartPreviousClose"));
        }
        return new Quote(
                symbol,
                inMajorUnits(price, currency),
                majorCurrency(currency),
                previousClose == null ? null : inMajorUnits(previousClose, currency),
                Instant.ofEpochSecond(time));
    }

    /** Daily closes on or after {@code from}, oldest first; days without a close (holidays) are skipped. */
    static List<DailyClose> parseHistory(String body, String symbol, LocalDate from) {
        JsonNode result = chartResult(body, symbol);
        JsonNode meta = result.path("meta");
        String currency = text(meta, "currency");
        if (currency == null) {
            throw new MarketDataUnavailableException("No currency in the history of " + symbol);
        }
        requireSupportedCurrency(currency, symbol);
        ZoneId zone = exchangeZone(meta);
        JsonNode timestamps = result.path("timestamp");
        JsonNode closes = result.path("indicators").path("quote").path(0).path("close");
        // Yahoo may append today's live bar after the last daily bar: by date, the later one wins.
        Map<LocalDate, DailyClose> byDate = new TreeMap<>();
        for (int i = 0; i < timestamps.size(); i++) {
            BigDecimal close = decimal(closes.path(i));
            if (close == null) {
                continue;
            }
            LocalDate date = Instant.ofEpochSecond(timestamps.path(i).asLong())
                    .atZone(zone)
                    .toLocalDate();
            if (!date.isBefore(from)) {
                byDate.put(date, new DailyClose(date, inMajorUnits(close, currency), majorCurrency(currency)));
            }
        }
        return new ArrayList<>(byDate.values());
    }

    static List<InstrumentCandidate> parseSearch(String body) {
        JsonNode quotes = readTree(body).path("quotes");
        List<InstrumentCandidate> candidates = new ArrayList<>();
        for (JsonNode q : quotes) {
            String symbol = text(q, "symbol");
            if (symbol == null) {
                continue;
            }
            String name = firstNonNull(text(q, "longname"), text(q, "shortname"), symbol);
            String exchange = firstNonNull(text(q, "exchDisp"), text(q, "exchange"), null);
            String type = firstNonNull(text(q, "quoteType"), text(q, "typeDisp"), null);
            candidates.add(new InstrumentCandidate(symbol, name, exchange, type, null));
        }
        return candidates;
    }

    private static JsonNode chartResult(String body, String symbol) {
        JsonNode chart = readTree(body).path("chart");
        JsonNode error = chart.path("error");
        if (!error.isMissingNode() && !error.isNull()) {
            throw new MarketDataUnavailableException(
                    "Yahoo error for " + symbol + ": " + firstNonNull(text(error, "description"), "unknown", null));
        }
        JsonNode result = chart.path("result").path(0);
        if (!result.isObject()) {
            throw new MarketDataUnavailableException("No data for " + symbol);
        }
        return result;
    }

    private static ZoneId exchangeZone(JsonNode meta) {
        String name = text(meta, "exchangeTimezoneName");
        if (name != null) {
            try {
                return ZoneId.of(name);
            } catch (DateTimeException e) {
                // fall back to the fixed offset
            }
        }
        return ZoneOffset.ofTotalSeconds((int) meta.path("gmtoffset").asLong(0));
    }

    private static JsonNode readTree(String body) {
        try {
            return JsonMapper.shared().readTree(body);
        } catch (JacksonException e) {
            throw new MarketDataUnavailableException("Unreadable response from Yahoo", e);
        }
    }

    private static boolean isPence(String currency) {
        return "GBp".equals(currency) || "GBX".equalsIgnoreCase(currency);
    }

    /**
     * Only pence are converted. Any other minor unit Yahoo uses (ZAc, ILA...) or unknown code is refused, so prices 100
     * times too high are never stored.
     */
    private static void requireSupportedCurrency(String currency, String symbol) {
        if (!isPence(currency) && !Money.isKnownCurrency(currency)) {
            throw new MarketDataUnavailableException("Unsupported quote currency " + currency + " for " + symbol);
        }
    }

    private static String majorCurrency(String currency) {
        return isPence(currency) ? "GBP" : currency;
    }

    private static BigDecimal inMajorUnits(BigDecimal value, String currency) {
        BigDecimal major = isPence(currency) ? value.movePointLeft(2) : value;
        return major.scale() > PRICE_SCALE ? major.setScale(PRICE_SCALE, RoundingMode.HALF_EVEN) : major;
    }

    private static BigDecimal decimal(JsonNode node) {
        return node.isNumber() ? node.decimalValue() : null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }

    private static String firstNonNull(String a, String b, String c) {
        return a != null ? a : b != null ? b : c;
    }
}
