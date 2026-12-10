package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.Money;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Deutsche Börse's delayed post-trade data (MiFIR Art. 13, free for non-commercial use, 15 minutes delayed). Each venue
 * publishes one gzipped file per minute with every trade: newline-delimited JSON objects with, among others,
 * {@code instrumentIdentificationCode} (ISIN), {@code price}, {@code priceCurrency}, {@code priceNotation}
 * ({@code MONE} = price per unit) and {@code tradingDateAndTime}. Files are kept until the next business day, so there
 * is no history and no search.
 *
 * <p>Each refresh downloads only the files published since the last one processed (the newest
 * {@value #MAX_FILES_PER_REFRESH} on the first run) and remembers the last trade of every ISIN seen. Xetra is asked
 * first; Börse Frankfurt and then Tradegate only for ISINs Xetra has not traded. An ISIN without a trade keeps its
 * previous quote.
 */
public class DeutscheBoersePriceProvider implements PriceProvider {

    static final String BASE_URL = "https://mfs.deutsche-boerse.com/api";
    static final int MAX_FILES_PER_REFRESH = 20;

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);
    private static final String USER_AGENT = "Maney/1.0 (personal finance app)";
    // A busy Xetra minute is ~40 KB gzipped (~400 KB of JSON); anything near these limits is not a trade file.
    private static final int MAX_LISTING_BYTES = 5 * 1024 * 1024;
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    private static final long MAX_UNZIPPED_BYTES = 200L * 1024 * 1024;
    private static final int MAX_REMEMBERED_ISINS = 200_000;
    private static final Pattern ISIN = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]");
    private static final Logger log = LoggerFactory.getLogger(DeutscheBoersePriceProvider.class);

    /** The venues, in order of preference. The name is the MIC stored as the quote's source. */
    enum Venue {
        XETR("DETR-posttrade", "Xetra"),
        XFRA("DFRA-posttrade", "Börse Frankfurt"),
        XGAT("DGAT-posttrade", "Tradegate");

        final String prefix;
        final String displayName;
        final Pattern fileName;

        Venue(String prefix, String displayName) {
            this.prefix = prefix;
            this.displayName = displayName;
            this.fileName = Pattern.compile(Pattern.quote(prefix) + "-\\d{4}-\\d{2}-\\d{2}T\\d{2}_\\d{2}\\.json\\.gz");
        }
    }

    private static final class VenueState {
        String lastProcessedFile;
        final Map<String, Quote> lastTrades = new HashMap<>();
    }

    private final RestClient http;
    private final Map<Venue, VenueState> venues = new EnumMap<>(Venue.class);

    DeutscheBoersePriceProvider(RestClient http) {
        this.http = http;
        for (Venue venue : Venue.values()) {
            venues.put(venue, new VenueState());
        }
    }

    public static DeutscheBoersePriceProvider create() {
        // Downloads redirect to a signed storage URL valid for a couple of seconds: follow redirects at once.
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        return new DeutscheBoersePriceProvider(
                configure(RestClient.builder()).requestFactory(requestFactory).build());
    }

    static RestClient.Builder configure(RestClient.Builder builder) {
        return builder.baseUrl(BASE_URL)
                .defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT)
                .defaultHeader(HttpHeaders.ACCEPT, "*/*");
    }

    @Override
    public String name() {
        return "deutsche-boerse";
    }

    @Override
    public PriceKey key() {
        return PriceKey.ISIN;
    }

    @Override
    public boolean providesHistory() {
        return false;
    }

    @Override
    public synchronized Map<String, Quote> latest(Collection<String> isins) {
        Set<String> wanted = new LinkedHashSet<>(isins);
        Map<String, Quote> quotes = new LinkedHashMap<>();
        for (Venue venue : Venue.values()) {
            if (quotes.size() == wanted.size()) {
                break;
            }
            try {
                update(venue);
            } catch (MarketDataUnavailableException e) {
                log.warn("{} trades not loaded: {}", venue.displayName, e.getMessage());
            }
            Map<String, Quote> trades = venues.get(venue).lastTrades;
            for (String isin : wanted) {
                Quote trade = trades.get(isin);
                if (trade != null) {
                    quotes.putIfAbsent(isin, trade);
                }
            }
        }
        return quotes;
    }

    /** The files keep two days at most: there is no history to load. */
    @Override
    public List<DailyClose> history(String isin, LocalDate from) {
        return List.of();
    }

    /**
     * There is no search API: an ISIN that traded in the recent files is returned as a candidate with its venue and
     * currency (no symbol or name: prices are keyed by ISIN); anything else gives an empty list.
     */
    @Override
    public synchronized List<InstrumentCandidate> search(String query) {
        String isin = query.trim().toUpperCase(Locale.ROOT);
        if (!ISIN.matcher(isin).matches()) {
            return List.of();
        }
        int failures = 0;
        for (Venue venue : Venue.values()) {
            try {
                update(venue);
            } catch (MarketDataUnavailableException e) {
                log.warn("{} trades not loaded: {}", venue.displayName, e.getMessage());
                failures++;
            }
            Quote trade = venues.get(venue).lastTrades.get(isin);
            if (trade != null) {
                return List.of(new InstrumentCandidate(null, null, venue.displayName, null, trade.currency()));
            }
        }
        if (failures == Venue.values().length) {
            throw new MarketDataUnavailableException("Deutsche Börse is unreachable");
        }
        return List.of();
    }

    /** Downloads the venue's files published since the last one processed and records their trades. */
    private void update(Venue venue) {
        VenueState state = venues.get(venue);
        List<String> files = filesToFetch(
                parseListing(download("/{prefix}", MAX_LISTING_BYTES, venue.prefix), venue),
                state.lastProcessedFile,
                MAX_FILES_PER_REFRESH);
        for (String file : files) {
            byte[] gzip;
            try {
                gzip = download("/download/{file}", MAX_FILE_BYTES, file);
            } catch (MarketDataUnavailableException e) {
                // The signed storage URL expires within seconds; one retry covers a slow redirect.
                gzip = download("/download/{file}", MAX_FILE_BYTES, file);
            }
            if (state.lastTrades.size() > MAX_REMEMBERED_ISINS) {
                state.lastTrades.clear();
            }
            readTrades(new ByteArrayInputStream(gzip), venue.name(), state.lastTrades);
            state.lastProcessedFile = file;
        }
    }

    private byte[] download(String uri, int maxBytes, Object... variables) {
        try {
            return http.get().uri(uri, variables).exchange((request, response) -> {
                if (!response.getStatusCode().is2xxSuccessful()) {
                    throw new MarketDataUnavailableException(
                            "HTTP " + response.getStatusCode().value() + " for " + uri);
                }
                return readLimited(response.getBody(), maxBytes);
            });
        } catch (RestClientException e) {
            throw new MarketDataUnavailableException("Deutsche Börse request failed: " + e.getMessage(), e);
        }
    }

    // --- Parsing: pure functions, unit-tested against fixtures. ---

    /**
     * File names from a listing ({@code {"CurrentFiles":["DETR-posttrade-2026-12-10T15_34.json.gz", ...]}}), newest
     * first. Names not of this venue's form are ignored.
     */
    static List<String> parseListing(byte[] json, Venue venue) {
        JsonNode files;
        try {
            files = JsonMapper.shared().readTree(json).path("CurrentFiles");
        } catch (JacksonException e) {
            throw new MarketDataUnavailableException("Unreadable Deutsche Börse listing", e);
        }
        List<String> names = new ArrayList<>();
        for (JsonNode file : files) {
            String name = file.isString() ? file.asString() : "";
            if (venue.fileName.matcher(name).matches()) {
                names.add(name);
            }
        }
        // The name ends with the UTC minute, so names sort chronologically.
        names.sort(Comparator.reverseOrder());
        return names;
    }

    /** Files newer than {@code lastProcessed} (all if null), at most the {@code max} newest, oldest first. */
    static List<String> filesToFetch(List<String> newestFirst, String lastProcessed, int max) {
        List<String> files = new ArrayList<>();
        for (String name : newestFirst) {
            if (files.size() == max || (lastProcessed != null && name.compareTo(lastProcessed) <= 0)) {
                break;
            }
            files.add(name);
        }
        return files.reversed();
    }

    /**
     * Reads a gzipped trade file into {@code lastTrades}, keeping the latest trade per ISIN. Lines that are not a priced
     * trade per unit in a known currency are skipped; an empty file has no trades.
     */
    static void readTrades(InputStream gzip, String source, Map<String, Quote> lastTrades) {
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(
                new LimitedInputStream(new GZIPInputStream(gzip), MAX_UNZIPPED_BYTES), StandardCharsets.UTF_8))) {
            String line;
            while ((line = lines.readLine()) != null) {
                Quote trade = parseTrade(line, source);
                if (trade != null) {
                    lastTrades.merge(
                            trade.key(), trade, (old, now) -> now.quotedAt().isBefore(old.quotedAt()) ? old : now);
                }
            }
        } catch (EOFException e) {
            // an empty file: no trades in that minute
        } catch (ZipException e) {
            throw new MarketDataUnavailableException("Not a gzip file: " + e.getMessage(), e);
        } catch (IOException e) {
            throw new MarketDataUnavailableException("Unreadable trade file: " + e.getMessage(), e);
        }
    }

    private static Quote parseTrade(String line, String source) {
        if (line.isBlank()) {
            return null;
        }
        try {
            JsonNode trade = JsonMapper.shared().readTree(line);
            String isin = text(trade, "instrumentIdentificationCode");
            String currency = text(trade, "priceCurrency");
            String time = text(trade, "tradingDateAndTime");
            JsonNode price = trade.path("price");
            if (isin == null
                    || !ISIN.matcher(isin).matches()
                    || !"MONE".equals(text(trade, "priceNotation"))
                    || !Money.isKnownCurrency(currency)
                    || time == null
                    || !price.isNumber()
                    || price.decimalValue().signum() <= 0) {
                return null;
            }
            BigDecimal value = price.decimalValue();
            return new Quote(isin, value, currency, null, Instant.parse(time), source);
        } catch (JacksonException | DateTimeParseException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private static byte[] readLimited(InputStream in, int maxBytes) throws IOException {
        byte[] body = in.readNBytes(maxBytes + 1);
        if (body.length > maxBytes) {
            throw new MarketDataUnavailableException("Response larger than " + maxBytes + " bytes refused");
        }
        return body;
    }

    /** Fails once more than {@code limit} bytes have been read (a gzip bomb, or not a trade file). */
    private static final class LimitedInputStream extends FilterInputStream {

        private final long limit;
        private long count;

        LimitedInputStream(InputStream in, long limit) {
            super(in);
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, length);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        private void count(int n) {
            count += n;
            if (count > limit) {
                throw new MarketDataUnavailableException("Trade file larger than " + limit + " bytes unzipped refused");
            }
        }
    }
}
