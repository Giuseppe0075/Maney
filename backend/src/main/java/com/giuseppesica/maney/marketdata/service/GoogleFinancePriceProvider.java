package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.Money;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Latest prices read from Google Finance's public quote page, {@code /finance/quote/{TICKER}:{EXCHANGE}?hl=en}; there
 * is no API. Instruments are keyed by ISIN like Deutsche Börse (which backs it up in {@link FallbackPriceProvider}), and
 * the listing comes from the instrument's symbol: Yahoo-style ({@code IWDA.AS} → {@code IWDA:AMS}, see
 * {@link #ticker}) or already in Google's form. Instruments without a usable symbol are not asked for.
 *
 * <p>The page embeds its data in {@code AF_initDataCallback({key: 'ds:2', hash: '…', data:<JSON>, …})}; in that JSON,
 * {@code data[0][0][0]} is the quote: {@code [mid, [ticker, exchange], name, type, currency, [price, change, changePct,
 * …], null, previousClose, colour, country, id, [epochSeconds], timeZone, …]}. A listing Google does not know has no
 * {@code ds:2} or {@code data:[[[null,[5]]]]}. Prices in pence ({@code GBX}) are converted to pounds.
 *
 * <p>Gentle by design: one request per instrument per call, at least {@code requestSpacing} apart, 10 s timeouts,
 * redirects not followed (a consent or "unusual traffic" page is no quote). Whatever goes wrong with one instrument
 * (not found, unexpected page, HTTP error) means no quote for it, logged at most hourly per ticker; a listing Google
 * does not know is not asked again for an hour. A network error or HTTP 429/503 stops asking Google for the rest of the
 * call, and 429/503 also for a while after.
 */
public class GoogleFinancePriceProvider implements PriceProvider {

    static final String BASE_URL = "https://www.google.com/finance";
    static final Duration TIMEOUT = Duration.ofSeconds(10);
    static final Duration LOG_INTERVAL = Duration.ofHours(1);
    /** How long a listing Google does not know is not asked again (it goes straight to the fallback). */
    static final Duration UNKNOWN_LISTING_TTL = Duration.ofHours(1);

    static final Duration MIN_BACKOFF = Duration.ofMinutes(10);

    // The page is ~1.2 MB (~250 KB gzipped); anything much larger is not a quote page.
    private static final int MAX_PAGE_BYTES = 8 * 1024 * 1024;
    private static final int PRICE_SCALE = 6;
    private static final String USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /** Yahoo symbol suffix → Google Finance exchange code. */
    static final Map<String, String> EXCHANGES = Map.ofEntries(
            Map.entry("AS", "AMS"),
            Map.entry("L", "LON"),
            Map.entry("DE", "ETR"),
            Map.entry("F", "FRA"),
            Map.entry("MI", "BIT"),
            Map.entry("PA", "EPA"),
            Map.entry("SW", "SWX"),
            Map.entry("BR", "EBR"),
            Map.entry("MC", "BME"),
            Map.entry("VI", "VIE"),
            Map.entry("LS", "ELI"),
            Map.entry("CO", "CPH"),
            Map.entry("ST", "STO"),
            Map.entry("HE", "HEL"),
            Map.entry("OL", "OSL"),
            Map.entry("IR", "ISE"));

    private static final Pattern TICKER = Pattern.compile("[A-Z0-9][A-Z0-9.\\-]{0,19}");
    private static final Pattern EXCHANGE = Pattern.compile("[A-Z][A-Z0-9]{1,9}");
    private static final Pattern DATA_BLOCK = Pattern.compile("AF_initDataCallback\\(\\s*\\{\\s*key:\\s*'ds:2'");
    private static final Pattern DATA_START = Pattern.compile("\\bdata\\s*:\\s*");
    // Google's data blocks are JSON followed by more of the call (", sideChannel: {}});"): read the first value only.
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final Logger log = LoggerFactory.getLogger(GoogleFinancePriceProvider.class);

    /** A Google Finance listing, {@code IWDA:AMS}. */
    record Ticker(String symbol, String exchange) {
        @Override
        public String toString() {
            return symbol + ":" + exchange;
        }
    }

    private final RestClient http;
    private final Duration requestSpacing;
    private final Clock clock;
    private final Object paceLock = new Object();
    private final Map<String, Instant> lastLogged = new ConcurrentHashMap<>();
    // Listings Google answered "not found" for, until when they are not asked again. Errors are never remembered.
    private final Map<Ticker, Instant> unknownUntil = new ConcurrentHashMap<>();
    private long nextRequestNanos = System.nanoTime();
    private volatile Instant backoffUntil = Instant.MIN;

    GoogleFinancePriceProvider(RestClient http, Duration requestSpacing, Clock clock) {
        this.http = http;
        this.requestSpacing = requestSpacing;
        this.clock = clock;
    }

    public static GoogleFinancePriceProvider create(Duration requestSpacing, Clock clock) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(TIMEOUT);
        return new GoogleFinancePriceProvider(
                configure(RestClient.builder()).requestFactory(requestFactory).build(), requestSpacing, clock);
    }

    /** Base URL and headers; shared with tests, which bind a mock server to the builder. */
    static RestClient.Builder configure(RestClient.Builder builder) {
        return builder.baseUrl(BASE_URL)
                .defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.TEXT_HTML_VALUE)
                .defaultHeader(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .defaultHeader(HttpHeaders.ACCEPT_ENCODING, "gzip");
    }

    @Override
    public String name() {
        return "google-finance";
    }

    @Override
    public PriceKey key() {
        return PriceKey.ISIN;
    }

    /** Quotes by key for the targets whose symbol maps to a Google listing; each listing is fetched once. */
    @Override
    public Map<String, Quote> latest(Collection<PriceTarget> targets) {
        Map<String, Ticker> wanted = new LinkedHashMap<>();
        for (PriceTarget target : targets) {
            Ticker ticker = ticker(target.symbol());
            if (ticker != null) {
                wanted.putIfAbsent(target.key(), ticker);
            }
        }
        Map<Ticker, Optional<Quote>> fetched = new LinkedHashMap<>();
        Map<String, Quote> quotes = new LinkedHashMap<>();
        for (Map.Entry<String, Ticker> entry : wanted.entrySet()) {
            Ticker ticker = entry.getValue();
            if (!fetched.containsKey(ticker) && isKnownUnknown(ticker)) {
                fetched.put(ticker, Optional.empty());
            }
            if (!fetched.containsKey(ticker)) {
                if (clock.instant().isBefore(backoffUntil)) {
                    logOnce("backoff", "Google Finance left alone until {}: {} not asked", backoffUntil, ticker);
                    break;
                }
                try {
                    fetched.put(ticker, fetch(ticker));
                } catch (StopException e) {
                    logOnce("stop", "Google Finance not asked for the rest of this refresh: {}", e.getMessage());
                    break;
                }
            }
            String key = entry.getKey();
            fetched.get(ticker)
                    .ifPresent(q -> quotes.put(
                            key, new Quote(key, q.price(), q.currency(), q.previousClose(), q.quotedAt(), q.source())));
        }
        return quotes;
    }

    /** Google Finance has no history here: Deutsche Börse (the fallback) answers for it. */
    @Override
    public boolean providesHistory() {
        return false;
    }

    @Override
    public List<DailyClose> history(String key, LocalDate from) {
        throw new MarketDataUnavailableException("Google Finance has no price history");
    }

    @Override
    public List<InstrumentCandidate> search(String query) {
        return List.of();
    }

    /**
     * The Google Finance listing of an instrument symbol: Yahoo-style {@code IWDA.AS} → {@code IWDA:AMS} (suffixes in
     * {@link #EXCHANGES}), or a symbol already in Google's {@code TICKER:EXCHANGE} form as is. Null when there is none:
     * no symbol, no suffix, an unknown suffix, or characters a ticker does not have.
     */
    static Ticker ticker(String symbol) {
        if (symbol == null) {
            return null;
        }
        String s = symbol.trim().toUpperCase(Locale.ROOT);
        int colon = s.indexOf(':');
        Ticker ticker;
        if (colon >= 0) {
            ticker = new Ticker(s.substring(0, colon), s.substring(colon + 1));
        } else {
            int dot = s.lastIndexOf('.');
            String exchange = dot < 0 ? null : EXCHANGES.get(s.substring(dot + 1));
            if (exchange == null) {
                return null;
            }
            ticker = new Ticker(s.substring(0, dot), exchange);
        }
        return TICKER.matcher(ticker.symbol()).matches()
                        && EXCHANGE.matcher(ticker.exchange()).matches()
                ? ticker
                : null;
    }

    /** One page: a quote, empty for no quote; throws {@link StopException} when Google should not be asked again. */
    private Optional<Quote> fetch(Ticker ticker) {
        pace();
        String page;
        try {
            page = http.get()
                    .uri("/quote/{symbol}:{exchange}?hl=en", ticker.symbol(), ticker.exchange())
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == HttpStatus.TOO_MANY_REQUESTS.value()
                                || status == HttpStatus.SERVICE_UNAVAILABLE.value()) {
                            backoffUntil = clock.instant().plus(MIN_BACKOFF);
                            throw new StopException("HTTP " + status + " for " + ticker);
                        }
                        if (status != HttpStatus.OK.value()) {
                            String location = response.getHeaders().getFirst(HttpHeaders.LOCATION);
                            logOnce(
                                    ticker.toString(),
                                    "Google Finance answered HTTP {} for {}{}",
                                    status,
                                    ticker,
                                    location == null ? "" : " (to " + hostOf(location) + ")");
                            return null;
                        }
                        String encoding = response.getHeaders().getFirst(HttpHeaders.CONTENT_ENCODING);
                        return read(response.getBody(), "gzip".equalsIgnoreCase(encoding));
                    });
        } catch (StopException e) {
            throw e;
        } catch (ResourceAccessException e) {
            throw new StopException(e.getMessage());
        } catch (RestClientException | MarketDataUnavailableException e) {
            logOnce(ticker.toString(), "No Google Finance quote for {}: {}", ticker, e.getMessage());
            return Optional.empty();
        }
        if (page == null) {
            return Optional.empty();
        }
        try {
            Optional<Quote> quote = parseQuote(page, ticker);
            if (quote.isEmpty()) {
                unknownUntil.put(ticker, clock.instant().plus(UNKNOWN_LISTING_TTL));
                if (shouldLog(ticker.toString())) {
                    log.info("Google Finance does not know {}: not asked again for an hour, Deutsche Börse is", ticker);
                }
            }
            return quote;
        } catch (MarketDataUnavailableException e) {
            logOnce(ticker.toString(), "No Google Finance quote for {}: {}", ticker, e.getMessage());
            return Optional.empty();
        }
    }

    private static String read(InputStream body, boolean gzipped) throws IOException {
        InputStream in = gzipped ? new GZIPInputStream(body) : body;
        byte[] bytes = in.readNBytes(MAX_PAGE_BYTES + 1);
        if (bytes.length > MAX_PAGE_BYTES) {
            throw new MarketDataUnavailableException("page larger than " + MAX_PAGE_BYTES + " bytes");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private void pace() {
        synchronized (paceLock) {
            long wait = nextRequestNanos - System.nanoTime();
            if (wait > 0) {
                try {
                    Thread.sleep(Duration.ofNanos(wait));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new StopException("interrupted");
                }
            }
            nextRequestNanos = System.nanoTime() + requestSpacing.toNanos();
        }
    }

    /** Whether Google said it does not know the listing less than {@link #UNKNOWN_LISTING_TTL} ago. */
    private boolean isKnownUnknown(Ticker ticker) {
        Instant until = unknownUntil.get(ticker);
        if (until == null) {
            return false;
        }
        if (clock.instant().isBefore(until)) {
            return true;
        }
        unknownUntil.remove(ticker, until);
        return false;
    }

    /** WARN at most once per {@link #LOG_INTERVAL} for {@code topic} (a ticker, or a provider-wide condition). */
    private void logOnce(String topic, String message, Object... args) {
        if (shouldLog(topic)) {
            log.warn(message, args);
        }
    }

    private boolean shouldLog(String topic) {
        Instant now = clock.instant();
        Instant last = lastLogged.get(topic);
        if (last != null && now.isBefore(last.plus(LOG_INTERVAL))) {
            return false;
        }
        lastLogged.put(topic, now);
        return true;
    }

    private static String hostOf(String location) {
        try {
            String host = URI.create(location).getHost();
            return host == null ? "a relative URL" : host;
        } catch (IllegalArgumentException e) {
            return "an invalid URL";
        }
    }

    // --- Parsing: a pure function of the page, unit-tested against fixtures. ---

    /**
     * The quote in the page's {@code ds:2} data block; empty when Google does not know the listing (no {@code ds:2}
     * block, or one without a quote).
     *
     * @throws MarketDataUnavailableException if the page is not a quote page or the data is not as expected
     */
    static Optional<Quote> parseQuote(String page, Ticker ticker) {
        Matcher block = DATA_BLOCK.matcher(page);
        if (!block.find()) {
            if (!page.contains("AF_initDataCallback")) {
                throw new MarketDataUnavailableException("not a Google Finance page");
            }
            return Optional.empty();
        }
        int scriptEnd = page.indexOf("</script>", block.end());
        Matcher start = DATA_START.matcher(page).region(block.end(), scriptEnd < 0 ? page.length() : scriptEnd);
        if (!start.find()) {
            throw new MarketDataUnavailableException("no data in the ds:2 block");
        }
        JsonNode data;
        try {
            data = JSON.readTree(page.substring(start.end(), scriptEnd < 0 ? page.length() : scriptEnd));
        } catch (JacksonException e) {
            throw new MarketDataUnavailableException("unreadable ds:2 data: " + e.getOriginalMessage());
        }
        JsonNode quote = data.path(0).path(0).path(0);
        if (quote.isNull()) {
            return Optional.empty(); // [[[null,[5]]]]: not found
        }
        if (!quote.isArray()) {
            throw new MarketDataUnavailableException("unexpected ds:2 data");
        }
        JsonNode listing = quote.path(1);
        if (!ticker.symbol().equalsIgnoreCase(listing.path(0).asString(""))
                || !ticker.exchange().equalsIgnoreCase(listing.path(1).asString(""))) {
            throw new MarketDataUnavailableException("the page is about " + listing + ", not " + ticker);
        }
        String currency = quote.path(4).isString() ? quote.path(4).asString() : null;
        BigDecimal price = decimal(quote.path(5).path(0));
        long epochSeconds = quote.path(11).path(0).isIntegralNumber()
                ? quote.path(11).path(0).asLong()
                : 0;
        if (currency == null || price == null || price.signum() <= 0 || epochSeconds <= 0) {
            throw new MarketDataUnavailableException("incomplete quote");
        }
        if (!isPence(currency) && !Money.isKnownCurrency(currency)) {
            throw new MarketDataUnavailableException("unsupported currency " + currency);
        }
        BigDecimal previousClose = decimal(quote.path(7));
        if (previousClose != null && previousClose.signum() <= 0) {
            previousClose = null;
        }
        return Optional.of(new Quote(
                ticker.toString(),
                inMajorUnits(price, currency),
                isPence(currency) ? "GBP" : currency,
                previousClose == null ? null : inMajorUnits(previousClose, currency),
                Instant.ofEpochSecond(epochSeconds),
                "GOOGLE:" + ticker.exchange()));
    }

    private static boolean isPence(String currency) {
        return "GBX".equalsIgnoreCase(currency) || "GBp".equals(currency);
    }

    private static BigDecimal inMajorUnits(BigDecimal value, String currency) {
        BigDecimal major = isPence(currency) ? value.movePointLeft(2) : value;
        return major.scale() > PRICE_SCALE ? major.setScale(PRICE_SCALE, RoundingMode.HALF_EVEN) : major;
    }

    private static BigDecimal decimal(JsonNode node) {
        return node.isNumber() ? node.decimalValue() : null;
    }

    /** Google should not be asked again in this call (network error, rate limit). */
    private static final class StopException extends RuntimeException {
        StopException(String message) {
            super(message, null, false, false);
        }
    }
}
