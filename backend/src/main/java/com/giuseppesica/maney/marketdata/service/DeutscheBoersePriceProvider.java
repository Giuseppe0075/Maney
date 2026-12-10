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
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Deutsche Börse's delayed post-trade data (MiFIR transparency, free, about 15 minutes late). Xetra, Börse Frankfurt
 * and Tradegate each publish one gzipped file per minute with every trade: newline-delimited JSON objects with, among
 * others, {@code instrumentIdentificationCode} (ISIN), {@code price}, {@code priceCurrency}, {@code priceNotation}
 * ({@code MONE} = price per unit), {@code tradingDateAndTime}, {@code venueOfExecution} and {@code flags}. Files are
 * kept for about two days, so there is no history and no name search.
 *
 * <p>Refreshes happen only while someone uses the app, so gaps are normal. For every ISIN asked for, each venue
 * remembers up to which file it has been read. A refresh reads only newer files, within the venue's trading hours, and
 * <b>backwards</b>: from the newest file of the newest trading day until every ISIN has a trade that day, then the same
 * from the end of each earlier day in the gap, whose last trades become that day's close. At most
 * {@value #MAX_FILES_PER_VENUE} files per venue and refresh (logged when reached).
 *
 * <p>Across venues the most recent trade wins (trades in the same minute: Xetra, then Frankfurt, then Tradegate), in
 * the instrument's own currency when it has one that day. Corrections, cancellations and trades that do not form a
 * price (MiFIR flags) are ignored. A file that cannot be read is logged and skipped; a network error stops that venue
 * for this refresh (its files are read again next time).
 *
 * <p>Thread safety: one refresh reads files at a time. A caller that cannot get that lock within
 * {@code LOCK_WAIT} (e.g. a manual refresh while a long catch-up runs) is answered from the trades already read.
 */
public class DeutscheBoersePriceProvider implements PriceProvider {

    static final String BASE_URL = "https://mfs.deutsche-boerse.com/api";
    static final int MAX_FILES_PER_VENUE = 400;
    static final int SEARCH_FILES_PER_VENUE = 5;
    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** MiFIR flags of trades that are not a market price: cancellations, amendments, duplicates, negotiated etc. */
    static final Set<String> EXCLUDED_FLAGS =
            Set.of("CANC", "AMND", "DUPL", "NPFT", "TNCP", "BENC", "NLIQ", "OILQ", "PRIC");

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration LOCK_WAIT = Duration.ofSeconds(2);
    private static final Duration DEFAULT_RATE_LIMIT_PAUSE = Duration.ofSeconds(5);
    private static final Duration MAX_RATE_LIMIT_PAUSE = Duration.ofSeconds(30);
    private static final int RATE_LIMIT_RETRIES = 2;
    private static final String USER_AGENT = "Maney/1.0 (personal finance app)";
    // A busy Xetra minute is ~160 KB gzipped (~1.5 MB of JSON, the closing auction); far more is not a trade file.
    private static final int MAX_LISTING_BYTES = 5 * 1024 * 1024;
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    static final long MAX_UNZIPPED_BYTES = 20L * 1024 * 1024;
    static final int MAX_LINE_CHARS = 64 * 1024;
    private static final int MAX_TRACKED_ISINS = 10_000;
    private static final Pattern ISIN = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]");
    private static final Pattern MIC = Pattern.compile("[A-Z0-9]{4}");
    private static final DateTimeFormatter FILE_MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH_mm");
    private static final Logger log = LoggerFactory.getLogger(DeutscheBoersePriceProvider.class);

    /**
     * The venues, in order of preference for trades in the same minute. The name is the source stored with the quote.
     * Hours (Europe/Berlin, weekdays) are the observed trading hours with a few minutes' margin: files outside them are
     * empty and are not downloaded.
     */
    enum Venue {
        XETR("DETR-posttrade", "Xetra", LocalTime.of(7, 55), LocalTime.of(22, 5)),
        XFRA("DFRA-posttrade", "Börse Frankfurt", LocalTime.of(7, 55), LocalTime.of(22, 5)),
        XGAT("DGAT-posttrade", "Tradegate", LocalTime.of(7, 25), LocalTime.of(23, 5));

        final String prefix;
        final String displayName;
        final LocalTime opens;
        final LocalTime closes;
        final Pattern fileName;

        Venue(String prefix, String displayName, LocalTime opens, LocalTime closes) {
            this.prefix = prefix;
            this.displayName = displayName;
            this.opens = opens;
            this.closes = closes;
            this.fileName = Pattern.compile(Pattern.quote(prefix) + "-\\d{4}-\\d{2}-\\d{2}T\\d{2}_\\d{2}\\.json\\.gz");
        }

        /** The minute a file covers, from its name ({@code DETR-posttrade-2026-12-10T15_34.json.gz}: UTC). */
        Instant minuteOf(String file) {
            String minute = file.substring(prefix.length() + 1, file.length() - ".json.gz".length());
            return LocalDateTime.parse(minute, FILE_MINUTE).toInstant(ZoneOffset.UTC);
        }

        boolean inSession(String file) {
            ZonedDateTime local = minuteOf(file).atZone(BERLIN);
            DayOfWeek day = local.getDayOfWeek();
            LocalTime time = local.toLocalTime();
            return day != DayOfWeek.SATURDAY
                    && day != DayOfWeek.SUNDAY
                    && !time.isBefore(opens)
                    && !time.isAfter(closes);
        }

        static String displayName(String source) {
            for (Venue venue : values()) {
                if (venue.name().equals(source)) {
                    return venue.displayName;
                }
            }
            return source;
        }

        static int rank(String source) {
            for (Venue venue : values()) {
                if (venue.name().equals(source)) {
                    return venue.ordinal();
                }
            }
            return values().length;
        }
    }

    /**
     * Most recent first by minute; in the same minute the preferred venue, then the exact time. Trades are published
     * per minute by each venue, so the minute is as precise as a comparison across venues gets.
     */
    static final Comparator<Quote> RECENCY = Comparator.comparing(
                    (Quote q) -> q.quotedAt().truncatedTo(ChronoUnit.MINUTES))
            .thenComparing(q -> -Venue.rank(q.source()))
            .thenComparing(Quote::quotedAt);

    /**
     * What is known about one ISIN at one venue: files up to {@code readUpTo} have been read for it; {@code trades} is
     * its latest trade per currency on {@code day} (its latest trading day seen).
     */
    record IsinState(String readUpTo, LocalDate day, Map<String, Quote> trades) {}

    /** A trade file that cannot be used (corrupt, truncated, too big): skipped, unlike network errors. */
    static final class BadTradeFileException extends RuntimeException {
        BadTradeFileException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final class RateLimitedException extends RuntimeException {
        final Duration pause;

        RateLimitedException(Duration pause) {
            super("rate limited", null, false, false);
            this.pause = pause;
        }
    }

    private final RestClient http;
    private final Map<Venue, Map<String, IsinState>> states = new EnumMap<>(Venue.class);
    private final ReentrantLock updateLock = new ReentrantLock();

    DeutscheBoersePriceProvider(RestClient http) {
        this.http = http;
        for (Venue venue : Venue.values()) {
            states.put(venue, new ConcurrentHashMap<>());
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
    public Map<String, Quote> latest(Collection<PriceTarget> targets) {
        Map<String, String> wanted = new LinkedHashMap<>();
        targets.forEach(t -> wanted.put(t.key(), t.currency()));
        if (wanted.isEmpty()) {
            return Map.of();
        }
        // This refresh's trades: ISIN -> trading day -> each venue's latest trade per currency.
        Map<String, Map<LocalDate, List<Quote>>> read = new HashMap<>();
        if (lock()) {
            try {
                for (Venue venue : Venue.values()) {
                    try {
                        update(venue, wanted, read);
                    } catch (MarketDataUnavailableException e) {
                        log.warn("{} trades not loaded: {}", venue.displayName, e.getMessage());
                    }
                }
            } finally {
                updateLock.unlock();
            }
        } else {
            log.info("Deutsche Börse files are being read by another refresh: answering from the trades already read");
        }
        Map<String, Quote> quotes = new LinkedHashMap<>();
        wanted.forEach((isin, currency) -> {
            Quote quote = quote(isin, currency, read.getOrDefault(isin, Map.of()));
            if (quote != null) {
                quotes.put(isin, quote);
            }
        });
        return quotes;
    }

    /** The files keep two days at most: there is no history to load. */
    @Override
    public List<DailyClose> history(String isin, LocalDate from) {
        return List.of();
    }

    /**
     * There is no search API: an ISIN with a known trade, or one in the newest {@value #SEARCH_FILES_PER_VENUE}
     * trading-hours files of a venue, is returned as a candidate with its venue and currency (no symbol or name:
     * prices are keyed by ISIN); anything else gives an empty list. Never waits for a running refresh.
     */
    @Override
    public List<InstrumentCandidate> search(String query) {
        String isin = query.trim().toUpperCase(Locale.ROOT);
        if (!ISIN.matcher(isin).matches()) {
            return List.of();
        }
        Optional<Quote> known = states.values().stream()
                .map(s -> s.get(isin))
                .filter(s -> s != null && s.day() != null)
                .flatMap(s -> s.trades().values().stream())
                .max(RECENCY);
        if (known.isPresent()) {
            return List.of(candidate(known.get()));
        }
        int failures = 0;
        for (Venue venue : Venue.values()) {
            try {
                List<String> recent = parseListing(downloadListing(venue), venue).stream()
                        .filter(venue::inSession)
                        .limit(SEARCH_FILES_PER_VENUE)
                        .toList();
                for (String file : recent) {
                    Optional<Quote> trade = readFile(venue, file).stream()
                            .filter(t -> t.key().equals(isin))
                            .max(RECENCY);
                    if (trade.isPresent()) {
                        return List.of(candidate(trade.get()));
                    }
                }
            } catch (MarketDataUnavailableException e) {
                log.warn("{} not searched: {}", venue.displayName, e.getMessage());
                failures++;
            }
        }
        if (failures == Venue.values().length) {
            throw new MarketDataUnavailableException("Deutsche Börse is unreachable");
        }
        return List.of();
    }

    private static InstrumentCandidate candidate(Quote trade) {
        return new InstrumentCandidate(null, null, Venue.displayName(trade.source()), null, trade.currency());
    }

    private boolean lock() {
        try {
            return updateLock.tryLock(LOCK_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * The latest quote of an ISIN from what the venues know: their most recent trading day, the own currency if traded
     * in it that day, the most recent trade. The closes of earlier days read by this refresh go with it.
     */
    private Quote quote(String isin, String currency, Map<LocalDate, List<Quote>> read) {
        List<IsinState> known = states.values().stream()
                .map(s -> s.get(isin))
                .filter(s -> s != null && s.day() != null)
                .toList();
        Optional<LocalDate> day = known.stream().map(IsinState::day).max(Comparator.naturalOrder());
        if (day.isEmpty()) {
            return null;
        }
        Quote latest = best(
                        known.stream()
                                .filter(s -> s.day().equals(day.get()))
                                .flatMap(s -> s.trades().values().stream())
                                .toList(),
                        currency)
                .orElseThrow();
        List<DailyClose> closes = read.entrySet().stream()
                .filter(e -> e.getKey().isBefore(day.get()))
                .sorted(Map.Entry.comparingByKey())
                .flatMap(e -> best(e.getValue(), currency).stream()
                        .map(t -> new DailyClose(e.getKey(), t.price(), t.currency())))
                .toList();
        return new Quote(isin, latest.price(), latest.currency(), null, latest.quotedAt(), latest.source(), closes);
    }

    /** The most recent trade, among those in {@code currency} if there are any. */
    static Optional<Quote> best(Collection<Quote> trades, String currency) {
        List<Quote> own =
                trades.stream().filter(t -> t.currency().equals(currency)).toList();
        return (own.isEmpty() ? trades : own).stream().max(RECENCY);
    }

    /**
     * Reads the venue's new files for the wanted ISINs (see the class comment), records what it finds in the venue's
     * state and in {@code read}, and moves each ISIN's read position to the newest file. On a network error the trades
     * found so far are kept but the positions do not move, so the next refresh reads those files again.
     */
    private void update(Venue venue, Map<String, String> wanted, Map<String, Map<LocalDate, List<Quote>>> read) {
        Map<String, IsinState> known = states.get(venue);
        if (known.size() > MAX_TRACKED_ISINS) {
            known.clear();
        }
        List<String> listing = parseListing(downloadListing(venue), venue);
        if (listing.isEmpty()) {
            return;
        }
        // ISIN -> trading day -> currency -> latest trade, from this venue in this refresh.
        Map<String, Map<LocalDate, Map<String, Quote>>> found = new HashMap<>();
        boolean complete = false;
        try {
            int downloads = 0;
            days:
            for (Map.Entry<LocalDate, List<String>> day :
                    tradingDayFiles(listing, venue).entrySet()) {
                Set<String> done = new HashSet<>();
                for (String file : day.getValue()) {
                    Set<String> open = openIsins(venue, file, day.getKey(), wanted, done, known, read);
                    if (open.isEmpty()) {
                        break; // older files of this day cannot change anything either
                    }
                    if (downloads == MAX_FILES_PER_VENUE) {
                        log.warn(
                                "{}: read the newest {} files, older ones skipped; {} ISIN(s) may miss a trade",
                                venue.displayName,
                                MAX_FILES_PER_VENUE,
                                open.size());
                        break days;
                    }
                    downloads++;
                    for (Quote trade : readFile(venue, file)) {
                        if (open.contains(trade.key())) {
                            found.computeIfAbsent(trade.key(), k -> new HashMap<>())
                                    .computeIfAbsent(
                                            trade.quotedAt().atZone(BERLIN).toLocalDate(), k -> new HashMap<>())
                                    .merge(trade.currency(), trade, DeutscheBoersePriceProvider::later);
                        }
                    }
                    for (String isin : open) {
                        Map<String, Quote> thatDay =
                                found.getOrDefault(isin, Map.of()).getOrDefault(day.getKey(), Map.of());
                        if (thatDay.containsKey(wanted.get(isin))) {
                            done.add(isin);
                        }
                    }
                }
            }
            complete = true;
        } finally {
            record(known, wanted.keySet(), found, read, complete ? listing.getFirst() : null);
        }
    }

    /**
     * ISINs a file can still tell something about: not yet read up to it, no own-currency trade found later that day
     * at this venue, and no own-currency trade at a preferred venue in a later minute.
     */
    private static Set<String> openIsins(
            Venue venue,
            String file,
            LocalDate day,
            Map<String, String> wanted,
            Set<String> done,
            Map<String, IsinState> known,
            Map<String, Map<LocalDate, List<Quote>>> read) {
        Instant minute = venue.minuteOf(file);
        Set<String> open = new HashSet<>();
        wanted.forEach((isin, currency) -> {
            IsinState state = known.get(isin);
            if (done.contains(isin)
                    || (state != null && state.readUpTo() != null && file.compareTo(state.readUpTo()) <= 0)) {
                return;
            }
            Optional<Quote> preferred = read.getOrDefault(isin, Map.of()).getOrDefault(day, List.of()).stream()
                    .filter(t -> t.currency().equals(currency))
                    .max(RECENCY);
            // A file's trades are from its minute (or just before): none can beat a trade from a later minute.
            if (preferred.isPresent()
                    && minute.isBefore(preferred.get().quotedAt().truncatedTo(ChronoUnit.MINUTES))) {
                return;
            }
            open.add(isin);
        });
        return open;
    }

    private static void record(
            Map<String, IsinState> known,
            Set<String> isins,
            Map<String, Map<LocalDate, Map<String, Quote>>> found,
            Map<String, Map<LocalDate, List<Quote>>> read,
            String readUpTo) {
        for (String isin : isins) {
            IsinState old = known.get(isin);
            LocalDate day = old == null ? null : old.day();
            Map<String, Quote> trades = old == null ? Map.of() : old.trades();
            Map<LocalDate, Map<String, Quote>> days = found.getOrDefault(isin, Map.of());
            if (!days.isEmpty()) {
                LocalDate newest =
                        days.keySet().stream().max(Comparator.naturalOrder()).orElseThrow();
                if (day == null || newest.isAfter(day)) {
                    day = newest;
                    trades = Map.copyOf(days.get(newest));
                } else if (newest.equals(day)) {
                    Map<String, Quote> merged = new HashMap<>(trades);
                    days.get(newest).forEach((c, t) -> merged.merge(c, t, DeutscheBoersePriceProvider::later));
                    trades = Map.copyOf(merged);
                }
            }
            String position = readUpTo != null ? readUpTo : old == null ? null : old.readUpTo();
            if (position != null || day != null) {
                known.put(isin, new IsinState(position, day, trades));
            }
            days.forEach((d, byCurrency) -> read.computeIfAbsent(isin, k -> new HashMap<>())
                    .computeIfAbsent(d, k -> new ArrayList<>())
                    .addAll(byCurrency.values()));
        }
    }

    private static Quote later(Quote a, Quote b) {
        return b.quotedAt().isAfter(a.quotedAt()) ? b : a;
    }

    /** Trading-hours files grouped by trading day (Europe/Berlin), newest day first, each newest file first. */
    static Map<LocalDate, List<String>> tradingDayFiles(List<String> newestFirst, Venue venue) {
        Map<LocalDate, List<String>> days = new LinkedHashMap<>();
        for (String file : newestFirst) {
            if (venue.inSession(file)) {
                LocalDate day = venue.minuteOf(file).atZone(BERLIN).toLocalDate();
                days.computeIfAbsent(day, d -> new ArrayList<>()).add(file);
            }
        }
        return days;
    }

    private byte[] downloadListing(Venue venue) {
        try {
            return download("/{prefix}", MAX_LISTING_BYTES, venue.prefix);
        } catch (BadTradeFileException e) {
            throw new MarketDataUnavailableException("Deutsche Börse listing refused: " + e.getMessage(), e);
        }
    }

    /** The file's trades; an unusable file is logged and gives none. Network errors propagate. */
    private List<Quote> readFile(Venue venue, String file) {
        try {
            byte[] gzip;
            try {
                gzip = download("/download/{file}", MAX_FILE_BYTES, file);
            } catch (MarketDataUnavailableException e) {
                // The signed storage URL expires within seconds; one retry covers a slow redirect.
                gzip = download("/download/{file}", MAX_FILE_BYTES, file);
            }
            return readTrades(gzip, venue.name());
        } catch (BadTradeFileException e) {
            log.warn("{} skipped: {}", file, e.getMessage());
            return List.of();
        }
    }

    /** GET with a size limit; on HTTP 429 waits ({@code Retry-After}, at most 30 s) and tries again, twice. */
    private byte[] download(String uri, int maxBytes, Object... variables) {
        for (int attempt = 0; ; attempt++) {
            try {
                return http.get().uri(uri, variables).exchange((request, response) -> {
                    if (response.getStatusCode().value() == HttpStatus.TOO_MANY_REQUESTS.value()) {
                        throw new RateLimitedException(retryAfter(response.getHeaders()));
                    }
                    if (!response.getStatusCode().is2xxSuccessful()) {
                        throw new MarketDataUnavailableException(
                                "HTTP " + response.getStatusCode().value() + " for " + uri);
                    }
                    return readLimited(response.getBody(), maxBytes);
                });
            } catch (RateLimitedException e) {
                if (attempt == RATE_LIMIT_RETRIES) {
                    throw new MarketDataUnavailableException("Deutsche Börse rate limit reached");
                }
                log.info("Deutsche Börse rate limit: waiting {} s", e.pause.toSeconds());
                pause(e.pause);
            } catch (RestClientException e) {
                throw new MarketDataUnavailableException("Deutsche Börse request failed: " + e.getMessage(), e);
            }
        }
    }

    private static Duration retryAfter(HttpHeaders headers) {
        try {
            String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
            Duration pause =
                    value == null ? DEFAULT_RATE_LIMIT_PAUSE : Duration.ofSeconds(Long.parseLong(value.trim()));
            return pause.isNegative()
                    ? Duration.ZERO
                    : pause.compareTo(MAX_RATE_LIMIT_PAUSE) > 0 ? MAX_RATE_LIMIT_PAUSE : pause;
        } catch (NumberFormatException e) {
            return DEFAULT_RATE_LIMIT_PAUSE; // an HTTP date: not worth parsing
        }
    }

    private static void pause(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MarketDataUnavailableException("Interrupted");
        }
    }

    // --- Parsing: pure functions, unit-tested against fixtures. ---

    /**
     * Per-minute file names from a listing ({@code {"CurrentFiles":["DETR-posttrade-2026-12-10T15_34.json.gz", ...]}}),
     * newest first. Other names (the daily summary file, other venues) are ignored.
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

    /**
     * The trades of a gzipped file that are a price per unit in a known currency, without correction or non-price
     * flags. A 0-byte file or an empty gzip has no trades; a truncated or corrupt gzip, more than
     * {@value #MAX_UNZIPPED_BYTES} bytes unzipped or a line longer than {@value #MAX_LINE_CHARS} characters is a bad
     * file. Lines that are not such a trade are skipped.
     */
    static List<Quote> readTrades(byte[] gzip, String fileVenue) {
        if (gzip.length == 0) {
            return List.of();
        }
        List<Quote> trades = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new LimitedInputStream(new GZIPInputStream(new ByteArrayInputStream(gzip)), MAX_UNZIPPED_BYTES),
                StandardCharsets.UTF_8))) {
            StringBuilder line = new StringBuilder();
            int c;
            while ((c = in.read()) != -1) {
                if (c == '\n') {
                    addTrade(trades, line, fileVenue);
                    line.setLength(0);
                } else if (line.length() == MAX_LINE_CHARS) {
                    throw new BadTradeFileException("a line longer than " + MAX_LINE_CHARS + " characters", null);
                } else {
                    line.append((char) c);
                }
            }
            addTrade(trades, line, fileVenue);
        } catch (EOFException e) {
            throw new BadTradeFileException("truncated gzip", e);
        } catch (ZipException e) {
            throw new BadTradeFileException("not a gzip file: " + e.getMessage(), e);
        } catch (IOException e) {
            throw new BadTradeFileException("unreadable: " + e.getMessage(), e);
        }
        return trades;
    }

    private static void addTrade(List<Quote> trades, CharSequence line, String fileVenue) {
        Quote trade = parseTrade(line.toString(), fileVenue);
        if (trade != null) {
            trades.add(trade);
        }
    }

    private static Quote parseTrade(String line, String fileVenue) {
        if (line.isBlank()) {
            return null;
        }
        try {
            JsonNode trade = JsonMapper.shared().readTree(line);
            String isin = text(trade, "instrumentIdentificationCode");
            String currency = text(trade, "priceCurrency");
            String time = text(trade, "tradingDateAndTime");
            String flags = text(trade, "flags");
            JsonNode price = trade.path("price");
            if (isin == null
                    || !ISIN.matcher(isin).matches()
                    || !"MONE".equals(text(trade, "priceNotation"))
                    || !Money.isKnownCurrency(currency)
                    || time == null
                    || !price.isNumber()
                    || price.decimalValue().signum() <= 0
                    || (flags != null && hasExcludedFlag(flags))) {
                return null;
            }
            BigDecimal value = price.decimalValue();
            String source = source(text(trade, "venueOfExecution"), fileVenue);
            return new Quote(isin, value, currency, null, Instant.parse(time), source);
        } catch (JacksonException | DateTimeParseException e) {
            return null;
        }
    }

    private static boolean hasExcludedFlag(String flags) {
        for (String flag : flags.split(",")) {
            if (EXCLUDED_FLAGS.contains(flag.trim())) {
                return true;
            }
        }
        return false;
    }

    /** The venue stored as the quote's source, from the MIC the trade was executed on. */
    static String source(String venueOfExecution, String fileVenue) {
        if (venueOfExecution == null || !MIC.matcher(venueOfExecution).matches()) {
            return fileVenue;
        }
        return switch (venueOfExecution) {
            case "XETA", "XETB", "XEMA", "XETS" -> Venue.XETR.name();
            case "FRAA", "FRAB", "FRAS" -> Venue.XFRA.name();
            case "XGAT", "XGRM" -> Venue.XGAT.name();
            default -> venueOfExecution;
        };
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private static byte[] readLimited(InputStream in, int maxBytes) throws IOException {
        byte[] body = in.readNBytes(maxBytes + 1);
        if (body.length > maxBytes) {
            throw new BadTradeFileException("larger than " + maxBytes + " bytes", null);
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

        private void count(int n) throws IOException {
            count += n;
            if (count > limit) {
                throw new IOException("larger than " + limit + " bytes unzipped");
            }
        }
    }
}
