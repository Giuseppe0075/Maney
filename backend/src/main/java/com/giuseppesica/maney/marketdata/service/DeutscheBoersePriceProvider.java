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
import java.util.EnumSet;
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
import java.util.regex.Matcher;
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
 * and Tradegate each publish one gzipped file per minute with every trade, newline-delimited JSON objects with, among
 * others, {@code instrumentIdentificationCode} (ISIN), {@code price}, {@code priceCurrency}, {@code priceNotation}
 * ({@code MONE} = price per unit), {@code tradingDateAndTime}, {@code venueOfExecution} and {@code flags}; and one file
 * per completed day with all of that day's trades. Files are kept for about two days, so there is no history and no
 * name search.
 *
 * <p>Refreshes happen only while someone uses the app, so gaps are normal. For every ISIN asked for, each venue
 * remembers up to which file it has read it; the files read since are remembered (only the trades of the ISINs asked
 * for). For each day after that position the venue's trading-hours minute files are read <b>backwards</b>, from the
 * newest, until the ISIN has a trade in its currency that day (or another venue has one in a later minute); a completed
 * earlier day is read from its daily file instead. Each refresh downloads at most {@code maxDownloads} files, newest
 * first across venues (so the latest price comes before the closes of earlier days), at least {@code requestSpacing}
 * apart; the next refresh continues where it stopped. An ISIN with no known trade at all (just added) reads the
 * newest daily file first, so it has the last close after one download instead of after many minute files. When an ISIN has nothing left to read at a venue, its position
 * moves to the newest file.
 *
 * <p>Across venues the most recent trade wins (trades in the same minute: Xetra, then Frankfurt, then Tradegate), in
 * the instrument's own currency when it has one that day. Corrections, cancellations and trades that do not form a
 * price (MiFIR flags) are ignored. A file that cannot be read is logged and counts as read (a daily file is then
 * replaced by the minute files); a network error stops that venue for this refresh; HTTP 429 stops it and leaves it
 * alone for at least a minute.
 *
 * <p>Thread safety: one refresh reads files at a time. A caller that cannot get that lock within {@code LOCK_WAIT}
 * (e.g. a manual refresh while a catch-up runs) is answered from what is already known.
 */
public class DeutscheBoersePriceProvider implements PriceProvider {

    static final String BASE_URL = "https://mfs.deutsche-boerse.com/api";
    static final int SEARCH_FILES_PER_VENUE = 3;
    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** MiFIR flags of trades that are not a market price: cancellations, amendments, duplicates, negotiated etc. */
    static final Set<String> EXCLUDED_FLAGS =
            Set.of("CANC", "AMND", "DUPL", "NPFT", "TNCP", "BENC", "NLIQ", "OILQ", "PRIC");

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration LOCK_WAIT = Duration.ofSeconds(2);
    /** A 429 asking to wait at most this long is retried once; anything else stops the venue. */
    private static final Duration SHORT_RETRY_AFTER = Duration.ofSeconds(5);

    private static final Duration MIN_BACKOFF = Duration.ofMinutes(1);
    private static final String USER_AGENT = "Maney/1.0 (personal finance app)";
    // A busy Xetra minute is ~40 KB gzipped, the closing auction ~160 KB; a Xetra daily file ~15 MB (~10x unzipped).
    private static final int MAX_LISTING_BYTES = 5 * 1024 * 1024;
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    private static final int MAX_DAILY_FILE_BYTES = 40 * 1024 * 1024;
    static final long MAX_UNZIPPED_BYTES = 20L * 1024 * 1024;
    private static final long MAX_DAILY_UNZIPPED_BYTES = 1024L * 1024 * 1024;
    static final int MAX_LINE_CHARS = 64 * 1024;
    private static final int MAX_TRACKED_ISINS = 10_000;
    private static final Pattern ISIN = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]");
    private static final Pattern MIC = Pattern.compile("[A-Z0-9]{4}");
    private static final String ISIN_FIELD = "\"instrumentIdentificationCode\":\"";
    private static final DateTimeFormatter FILE_MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH_mm");
    private static final Logger log = LoggerFactory.getLogger(DeutscheBoersePriceProvider.class);

    /**
     * The venues, in order of preference for trades in the same minute. The name is the source stored with the quote.
     * Hours (Europe/Berlin, weekdays) are the observed trading hours with a few minutes' margin: minute files outside
     * them are empty and are not downloaded.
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
        final Pattern dailyFileName;

        Venue(String prefix, String displayName, LocalTime opens, LocalTime closes) {
            this.prefix = prefix;
            this.displayName = displayName;
            this.opens = opens;
            this.closes = closes;
            this.fileName = Pattern.compile(Pattern.quote(prefix) + "-\\d{4}-\\d{2}-\\d{2}T\\d{2}_\\d{2}\\.json\\.gz");
            this.dailyFileName = Pattern.compile(Pattern.quote(prefix) + "-daily-(\\d{4}-\\d{2}-\\d{2})\\.json\\.gz");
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
     * A venue's listing: per-minute files in trading hours by trading day (newest day first, each newest file first),
     * daily files by day, and the newest per-minute file name (in hours or not).
     */
    record Listing(Map<LocalDate, List<String>> days, Map<LocalDate, String> daily, String newest) {}

    /**
     * What is known about one ISIN at one venue up to {@code readUpTo}: its latest trade per currency on {@code day} (its
     * latest trading day seen).
     */
    record IsinState(String readUpTo, LocalDate day, Map<String, Quote> trades) {}

    /**
     * A file read for some ISINs: their latest trade per currency in it. A daily file that could not be read is not
     * {@code usable}: the day's minute files are read instead.
     */
    record ReadFile(Set<String> readFor, Map<String, Map<String, Quote>> trades, boolean usable) {}

    /** One day of one ISIN at one venue: its trades in the files read; pending = {@code needed} must be read first. */
    record DayView(Map<String, Quote> trades, String needed) {
        boolean pending() {
            return needed != null;
        }
    }

    /** A file some ISIN needs, with what decides the order: newest day, then newest minute, then preferred venue. */
    record Needed(Venue venue, String file, LocalDate day, Instant minute, boolean daily) {}

    private static final Comparator<Needed> PRIORITY = Comparator.comparing(Needed::day)
            .thenComparing(Needed::minute)
            .thenComparing(n -> -n.venue().ordinal());

    /** A trade file that cannot be used (corrupt, truncated, too big): skipped, unlike network errors. */
    static final class BadTradeFileException extends RuntimeException {
        BadTradeFileException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** HTTP 429: the venue is left alone for {@code backoff}. */
    static final class RateLimitedException extends RuntimeException {
        final Duration retryAfter;

        RateLimitedException(Duration retryAfter) {
            super("rate limited", null, false, false);
            this.retryAfter = retryAfter;
        }
    }

    private static final class VenueData {
        final Map<String, IsinState> isins = new ConcurrentHashMap<>();
        final Map<String, ReadFile> files = new ConcurrentHashMap<>();
        volatile Instant backoffUntil = Instant.MIN;
    }

    private final RestClient http;
    private final int maxDownloads;
    private final Duration requestSpacing;
    private final Map<Venue, VenueData> venues = new EnumMap<>(Venue.class);
    private final ReentrantLock updateLock = new ReentrantLock();
    private final Object paceLock = new Object();
    private long nextRequestNanos = System.nanoTime();
    private volatile boolean catchingUp;

    DeutscheBoersePriceProvider(RestClient http, int maxDownloads, Duration requestSpacing) {
        this.http = http;
        this.maxDownloads = maxDownloads;
        this.requestSpacing = requestSpacing;
        for (Venue venue : Venue.values()) {
            venues.put(venue, new VenueData());
        }
    }

    public static DeutscheBoersePriceProvider create(int maxDownloads, Duration requestSpacing) {
        // Downloads redirect to a signed storage URL valid for a couple of seconds: follow redirects at once.
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        return new DeutscheBoersePriceProvider(
                configure(RestClient.builder()).requestFactory(requestFactory).build(), maxDownloads, requestSpacing);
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

    /** The last refresh used its whole download budget with files still to read. */
    @Override
    public boolean catchingUp() {
        return catchingUp;
    }

    @Override
    public Map<String, Quote> latest(Collection<PriceTarget> targets) {
        Map<String, String> wanted = new LinkedHashMap<>();
        targets.forEach(t -> wanted.put(t.key(), t.currency()));
        if (wanted.isEmpty()) {
            return Map.of();
        }
        if (!lock()) {
            log.info("Deutsche Börse files are being read by another refresh: answering from what is known");
            return answer(wanted, Map.of());
        }
        try {
            catchingUp = false;
            Map<Venue, Listing> listings = listings();
            Set<Venue> stopped = EnumSet.noneOf(Venue.class);
            int downloads = 0;
            while (true) {
                Map<Venue, Listing> open = new EnumMap<>(listings);
                stopped.forEach(open::remove);
                List<Needed> needed = needed(evaluate(wanted, open));
                if (needed.isEmpty()) {
                    break;
                }
                if (downloads == maxDownloads) {
                    catchingUp = true;
                    log.info(
                            "Deutsche Börse: {} files read, {} ISIN-day(s) still to read on the next refresh",
                            downloads,
                            needed.size());
                    break;
                }
                Needed next = needed.getFirst();
                downloads++;
                try {
                    read(next, wanted.keySet());
                } catch (RateLimitedException e) {
                    backOff(next.venue(), e);
                    stopped.add(next.venue());
                } catch (MarketDataUnavailableException e) {
                    log.warn("{} trades not loaded: {}", next.venue().displayName, e.getMessage());
                    stopped.add(next.venue());
                }
            }
            Map<Venue, Map<String, Map<LocalDate, DayView>>> views = evaluate(wanted, listings);
            Map<String, Quote> quotes = answer(wanted, views);
            views.forEach((venue, byIsin) -> advance(venue, listings.get(venue), byIsin));
            return quotes;
        } finally {
            updateLock.unlock();
        }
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
        Optional<Quote> known = venues.values().stream()
                .map(v -> v.isins.get(isin))
                .filter(s -> s != null && s.day() != null)
                .flatMap(s -> s.trades().values().stream())
                .max(RECENCY);
        if (known.isPresent()) {
            return List.of(candidate(known.get()));
        }
        int failures = 0;
        for (Venue venue : Venue.values()) {
            if (backedOff(venue)) {
                failures++;
                continue;
            }
            try {
                List<String> recent = listing(venue).days().values().stream()
                        .flatMap(List::stream)
                        .limit(SEARCH_FILES_PER_VENUE)
                        .toList();
                for (String file : recent) {
                    Optional<Quote> trade =
                            readTrades(
                                            downloadFile(file, MAX_FILE_BYTES),
                                            venue.name(),
                                            MAX_UNZIPPED_BYTES,
                                            Set.of(isin))
                                    .stream()
                                    .max(RECENCY);
                    if (trade.isPresent()) {
                        return List.of(candidate(trade.get()));
                    }
                }
            } catch (RateLimitedException e) {
                backOff(venue, e);
                failures++;
            } catch (BadTradeFileException | MarketDataUnavailableException e) {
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

    // --- Planning: what is known, what is still to read. ---

    /** Listings of the venues not backing off; a venue that fails is left out of this refresh. */
    private Map<Venue, Listing> listings() {
        Map<Venue, Listing> listings = new EnumMap<>(Venue.class);
        for (Venue venue : Venue.values()) {
            if (backedOff(venue)) {
                continue;
            }
            try {
                Listing listing = listing(venue);
                listings.put(venue, listing);
                VenueData data = venues.get(venue);
                // Files no longer listed are gone for good: forget them.
                Set<String> listed = new HashSet<>(listing.daily().values());
                listing.days().values().forEach(listed::addAll);
                data.files.keySet().retainAll(listed);
                if (data.isins.size() > MAX_TRACKED_ISINS) {
                    data.isins.clear();
                }
            } catch (RateLimitedException e) {
                backOff(venue, e);
            } catch (MarketDataUnavailableException e) {
                log.warn("{} trades not loaded: {}", venue.displayName, e.getMessage());
            }
        }
        return listings;
    }

    /**
     * For each venue with a listing and each wanted ISIN, the days after its read position. A first pass gives the
     * trades known per day; a second one uses them so a venue does not read minutes in which it cannot beat a trade
     * already known elsewhere.
     */
    private Map<Venue, Map<String, Map<LocalDate, DayView>>> evaluate(
            Map<String, String> wanted, Map<Venue, Listing> listings) {
        Map<String, Map<LocalDate, Instant>> floors = new HashMap<>();
        for (int pass = 0; pass < 2; pass++) {
            Map<Venue, Map<String, Map<LocalDate, DayView>>> views = new EnumMap<>(Venue.class);
            listings.forEach((venue, listing) -> {
                Map<String, Map<LocalDate, DayView>> byIsin = new LinkedHashMap<>();
                wanted.forEach((isin, currency) ->
                        byIsin.put(isin, view(venue, listing, isin, currency, floors.getOrDefault(isin, Map.of()))));
                views.put(venue, byIsin);
            });
            if (pass == 1) {
                return views;
            }
            wanted.forEach((isin, currency) -> known(isin, views)
                    .forEach((day, trades) -> trades.stream()
                            .filter(t -> t.currency().equals(currency))
                            .map(t -> t.quotedAt().truncatedTo(ChronoUnit.MINUTES))
                            .max(Comparator.naturalOrder())
                            .ifPresent(m -> floors.computeIfAbsent(isin, k -> new HashMap<>())
                                    .put(day, m))));
        }
        throw new IllegalStateException();
    }

    /** One ISIN at one venue: for each day after its read position, the trades found and the next file to read. */
    private Map<LocalDate, DayView> view(
            Venue venue, Listing listing, String isin, String currency, Map<LocalDate, Instant> floors) {
        VenueData data = venues.get(venue);
        IsinState state = data.isins.get(isin);
        String readUpTo = state == null ? null : state.readUpTo();
        LocalDate newestDay = listing.days().keySet().stream().findFirst().orElse(null);
        Map<LocalDate, DayView> days = new LinkedHashMap<>();
        for (Map.Entry<LocalDate, List<String>> entry : listing.days().entrySet()) {
            LocalDate day = entry.getKey();
            List<String> files = entry.getValue().stream()
                    .filter(f -> readUpTo == null || f.compareTo(readUpTo) > 0)
                    .toList();
            if (files.isEmpty()) {
                break; // this day and the older ones were read up to the position
            }
            String daily = day.isBefore(newestDay) ? listing.daily().get(day) : null;
            ReadFile dailyRead = daily == null ? null : data.files.get(daily);
            if (daily != null && (dailyRead == null || dailyRead.usable())) {
                days.put(
                        day,
                        dailyRead != null && dailyRead.readFor().contains(isin)
                                ? new DayView(dailyRead.trades().getOrDefault(isin, Map.of()), null)
                                : new DayView(Map.of(), daily));
                continue;
            }
            Map<String, Quote> trades = new HashMap<>();
            String needed = null;
            Instant floor = floors.get(day);
            for (String file : files) {
                // A file's trades are from its minute (or just before): none can beat a trade from a later minute.
                if (trades.containsKey(currency)
                        || (floor != null && venue.minuteOf(file).isBefore(floor))) {
                    break;
                }
                ReadFile read = data.files.get(file);
                if (read == null || !read.readFor().contains(isin)) {
                    needed = file;
                    break;
                }
                read.trades()
                        .getOrDefault(isin, Map.of())
                        .forEach((c, t) -> trades.merge(c, t, DeutscheBoersePriceProvider::later));
            }
            days.put(day, new DayView(Map.copyOf(trades), needed));
        }
        return days;
    }

    /**
     * Files still to read, in the order to read them: {@link #PRIORITY}, except that the daily files an ISIN with no
     * known trade at all needs come first. Reading today's minutes backwards can take many refreshes for a fund that
     * trades rarely, while one daily file gives it a price (the last close) at once; the minutes follow.
     */
    private List<Needed> needed(Map<Venue, Map<String, Map<LocalDate, DayView>>> views) {
        Set<String> unpriced = new HashSet<>();
        views.values()
                .forEach(byIsin -> byIsin.keySet().forEach(isin -> {
                    if (known(isin, views).values().stream().allMatch(List::isEmpty)) {
                        unpriced.add(isin);
                    }
                }));
        Map<String, Needed> needed = new HashMap<>();
        Set<String> firstPrice = new HashSet<>();
        views.forEach((venue, byIsin) -> byIsin.forEach((isin, days) -> days.forEach((day, view) -> {
            if (view.pending()) {
                boolean daily = !venue.fileName.matcher(view.needed()).matches();
                Instant minute =
                        daily ? day.atTime(LocalTime.MAX).atZone(BERLIN).toInstant() : venue.minuteOf(view.needed());
                needed.putIfAbsent(view.needed(), new Needed(venue, view.needed(), day, minute, daily));
                if (daily && unpriced.contains(isin)) {
                    firstPrice.add(view.needed());
                }
            }
        })));
        Comparator<Needed> order = Comparator.comparing((Needed n) -> firstPrice.contains(n.file()))
                .thenComparing(PRIORITY);
        return needed.values().stream().sorted(order.reversed()).toList();
    }

    /** Trades known per day for an ISIN: what the venues remember plus what the files read since show. */
    private Map<LocalDate, List<Quote>> known(String isin, Map<Venue, Map<String, Map<LocalDate, DayView>>> views) {
        Map<LocalDate, List<Quote>> known = new HashMap<>();
        venues.forEach((venue, data) -> {
            IsinState state = data.isins.get(isin);
            if (state != null && state.day() != null) {
                known.computeIfAbsent(state.day(), d -> new ArrayList<>())
                        .addAll(state.trades().values());
            }
            views.getOrDefault(venue, Map.of())
                    .getOrDefault(isin, Map.of())
                    .forEach((day, view) -> known.computeIfAbsent(day, d -> new ArrayList<>())
                            .addAll(view.trades().values()));
        });
        return known;
    }

    /**
     * The quote of each ISIN: its most recent known trading day, the own currency if traded in it that day, the most
     * recent trade. Earlier days read since the ISIN's positions and complete at every venue come with it as closes.
     */
    private Map<String, Quote> answer(
            Map<String, String> wanted, Map<Venue, Map<String, Map<LocalDate, DayView>>> views) {
        Map<String, Quote> quotes = new LinkedHashMap<>();
        wanted.forEach((isin, currency) -> {
            Map<LocalDate, List<Quote>> known = known(isin, views);
            Optional<LocalDate> quoteDay = known.entrySet().stream()
                    .filter(e -> !e.getValue().isEmpty())
                    .map(Map.Entry::getKey)
                    .max(Comparator.naturalOrder());
            if (quoteDay.isEmpty()) {
                return;
            }
            Set<LocalDate> read = new HashSet<>();
            Set<LocalDate> pending = new HashSet<>();
            views.values()
                    .forEach(byIsin -> byIsin.getOrDefault(isin, Map.of()).forEach((day, view) -> {
                        read.add(day);
                        if (view.pending()) {
                            pending.add(day);
                        }
                    }));
            Quote latest = best(known.get(quoteDay.get()), currency).orElseThrow();
            List<DailyClose> closes = read.stream()
                    .filter(day -> day.isBefore(quoteDay.get()) && !pending.contains(day))
                    .sorted()
                    .flatMap(day -> best(known.getOrDefault(day, List.of()), currency).stream()
                            .map(t -> new DailyClose(day, t.price(), t.currency())))
                    .toList();
            quotes.put(
                    isin,
                    new Quote(
                            isin, latest.price(), latest.currency(), null, latest.quotedAt(), latest.source(), closes));
        });
        return quotes;
    }

    /** The most recent trade, among those in {@code currency} if there are any. */
    static Optional<Quote> best(Collection<Quote> trades, String currency) {
        List<Quote> own =
                trades.stream().filter(t -> t.currency().equals(currency)).toList();
        return (own.isEmpty() ? trades : own).stream().max(RECENCY);
    }

    /** ISINs with nothing left to read at this venue: their position moves to the newest file, their trades with it. */
    private void advance(Venue venue, Listing listing, Map<String, Map<LocalDate, DayView>> byIsin) {
        if (listing.newest() == null) {
            return;
        }
        VenueData data = venues.get(venue);
        byIsin.forEach((isin, days) -> {
            if (days.values().stream().anyMatch(DayView::pending)) {
                return;
            }
            IsinState old = data.isins.get(isin);
            LocalDate day = old == null ? null : old.day();
            Map<String, Quote> trades = old == null ? Map.of() : old.trades();
            Optional<Map.Entry<LocalDate, DayView>> newest = days.entrySet().stream()
                    .filter(e -> !e.getValue().trades().isEmpty())
                    .findFirst(); // days are newest first
            if (newest.isPresent()) {
                LocalDate found = newest.get().getKey();
                if (day == null || found.isAfter(day)) {
                    day = found;
                    trades = newest.get().getValue().trades();
                } else if (found.equals(day)) {
                    Map<String, Quote> merged = new HashMap<>(trades);
                    newest.get()
                            .getValue()
                            .trades()
                            .forEach((c, t) -> merged.merge(c, t, DeutscheBoersePriceProvider::later));
                    trades = Map.copyOf(merged);
                }
            }
            data.isins.put(isin, new IsinState(listing.newest(), day, trades));
        });
    }

    private static Quote later(Quote a, Quote b) {
        return b.quotedAt().isAfter(a.quotedAt()) ? b : a;
    }

    // --- Downloads ---

    private boolean backedOff(Venue venue) {
        return Instant.now().isBefore(venues.get(venue).backoffUntil);
    }

    private void backOff(Venue venue, RateLimitedException e) {
        Duration backoff = e.retryAfter.compareTo(MIN_BACKOFF) > 0 ? e.retryAfter : MIN_BACKOFF;
        venues.get(venue).backoffUntil = Instant.now().plus(backoff);
        log.warn("{} rate-limits requests: left alone for {} s", venue.displayName, backoff.toSeconds());
    }

    private Listing listing(Venue venue) {
        byte[] json;
        try {
            json = download("/{prefix}", MAX_LISTING_BYTES, venue.prefix);
        } catch (BadTradeFileException e) {
            throw new MarketDataUnavailableException("Deutsche Börse listing refused: " + e.getMessage(), e);
        }
        List<String> names = parseNames(json);
        List<String> minutes = minuteFiles(names, venue);
        Map<LocalDate, String> daily = new HashMap<>();
        for (String name : names) {
            Matcher m = venue.dailyFileName.matcher(name);
            if (m.matches()) {
                daily.put(LocalDate.parse(m.group(1)), name);
            }
        }
        return new Listing(tradingDayFiles(minutes, venue), daily, minutes.isEmpty() ? null : minutes.getFirst());
    }

    /** Reads a file for the wanted ISINs. A bad file counts as read (no trades); a bad daily file as unusable. */
    private void read(Needed file, Set<String> isins) {
        Set<String> readFor = Set.copyOf(isins);
        VenueData data = venues.get(file.venue());
        try {
            List<Quote> trades = readTrades(
                    downloadFile(file.file(), file.daily() ? MAX_DAILY_FILE_BYTES : MAX_FILE_BYTES),
                    file.venue().name(),
                    file.daily() ? MAX_DAILY_UNZIPPED_BYTES : MAX_UNZIPPED_BYTES,
                    readFor);
            Map<String, Map<String, Quote>> latest = new HashMap<>();
            for (Quote trade : trades) {
                latest.computeIfAbsent(trade.key(), k -> new HashMap<>())
                        .merge(trade.currency(), trade, DeutscheBoersePriceProvider::later);
            }
            data.files.put(file.file(), new ReadFile(readFor, latest, true));
        } catch (BadTradeFileException e) {
            log.warn("{} skipped: {}", file.file(), e.getMessage());
            data.files.put(file.file(), new ReadFile(readFor, Map.of(), !file.daily()));
        }
    }

    private byte[] downloadFile(String file, int maxBytes) {
        try {
            return download("/download/{file}", maxBytes, file);
        } catch (MarketDataUnavailableException e) {
            // The signed storage URL expires within seconds; one retry covers a slow redirect.
            return download("/download/{file}", maxBytes, file);
        }
    }

    /**
     * GET with a size limit, at least {@code requestSpacing} after the previous request. HTTP 429 with a
     * {@code Retry-After} of at most 5 s is retried once after that pause; otherwise it throws
     * {@link RateLimitedException}.
     */
    private byte[] download(String uri, int maxBytes, Object... variables) {
        for (int attempt = 0; ; attempt++) {
            pace();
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
                if (attempt > 0 || e.retryAfter.compareTo(SHORT_RETRY_AFTER) > 0) {
                    throw e;
                }
                sleep(e.retryAfter);
            } catch (RestClientException e) {
                throw new MarketDataUnavailableException("Deutsche Börse request failed: " + e.getMessage(), e);
            }
        }
    }

    private void pace() {
        synchronized (paceLock) {
            long wait = nextRequestNanos - System.nanoTime();
            if (wait > 0) {
                sleep(Duration.ofNanos(wait));
            }
            nextRequestNanos = System.nanoTime() + requestSpacing.toNanos();
        }
    }

    /** {@code Retry-After} in seconds; missing or an HTTP date counts as a minute. */
    private static Duration retryAfter(HttpHeaders headers) {
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        try {
            return value == null ? MIN_BACKOFF : Duration.ofSeconds(Math.max(0, Long.parseLong(value.trim())));
        } catch (NumberFormatException e) {
            return MIN_BACKOFF;
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MarketDataUnavailableException("Interrupted");
        }
    }

    // --- Parsing: pure functions, unit-tested against fixtures. ---

    private static List<String> parseNames(byte[] json) {
        JsonNode files;
        try {
            files = JsonMapper.shared().readTree(json).path("CurrentFiles");
        } catch (JacksonException e) {
            throw new MarketDataUnavailableException("Unreadable Deutsche Börse listing", e);
        }
        List<String> names = new ArrayList<>();
        for (JsonNode file : files) {
            if (file.isString()) {
                names.add(file.asString());
            }
        }
        return names;
    }

    /**
     * Per-minute file names from a listing ({@code {"CurrentFiles":["DETR-posttrade-2026-12-10T15_34.json.gz", ...]}}),
     * newest first. Other names (daily files, other venues) are ignored.
     */
    static List<String> parseListing(byte[] json, Venue venue) {
        return minuteFiles(parseNames(json), venue);
    }

    private static List<String> minuteFiles(List<String> names, Venue venue) {
        // The name ends with the UTC minute, so names sort chronologically.
        return names.stream()
                .filter(n -> venue.fileName.matcher(n).matches())
                .sorted(Comparator.reverseOrder())
                .toList();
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

    /** {@link #readTrades(byte[], String, long, Set)} for every ISIN, with the minute-file limit. */
    static List<Quote> readTrades(byte[] gzip, String fileVenue) {
        return readTrades(gzip, fileVenue, MAX_UNZIPPED_BYTES, null);
    }

    /**
     * The trades of a gzipped file (only of {@code isins}, unless null) that are a price per unit in a known currency,
     * without correction or non-price flags. A 0-byte file or an empty gzip has no trades; a truncated or corrupt gzip,
     * more than {@code maxUnzipped} bytes unzipped or a line longer than {@value #MAX_LINE_CHARS} characters is a bad
     * file. Lines that are not such a trade are skipped.
     */
    static List<Quote> readTrades(byte[] gzip, String fileVenue, long maxUnzipped, Set<String> isins) {
        if (gzip.length == 0) {
            return List.of();
        }
        List<Quote> trades = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new LimitedInputStream(new GZIPInputStream(new ByteArrayInputStream(gzip)), maxUnzipped),
                StandardCharsets.UTF_8))) {
            StringBuilder line = new StringBuilder();
            int c;
            while ((c = in.read()) != -1) {
                if (c == '\n') {
                    addTrade(trades, line, fileVenue, isins);
                    line.setLength(0);
                } else if (line.length() == MAX_LINE_CHARS) {
                    throw new BadTradeFileException("a line longer than " + MAX_LINE_CHARS + " characters", null);
                } else {
                    line.append((char) c);
                }
            }
            addTrade(trades, line, fileVenue, isins);
        } catch (EOFException e) {
            throw new BadTradeFileException("truncated gzip", e);
        } catch (ZipException e) {
            throw new BadTradeFileException("not a gzip file: " + e.getMessage(), e);
        } catch (IOException e) {
            throw new BadTradeFileException("unreadable: " + e.getMessage(), e);
        }
        return trades;
    }

    private static void addTrade(List<Quote> trades, StringBuilder line, String fileVenue, Set<String> isins) {
        if (isins != null) {
            // Daily files have millions of lines: skip other ISINs without parsing (compact JSON, as published).
            int at = line.indexOf(ISIN_FIELD);
            if (at >= 0) {
                int start = at + ISIN_FIELD.length();
                if (start + 12 > line.length() || !isins.contains(line.substring(start, start + 12))) {
                    return;
                }
            }
        }
        Quote trade = parseTrade(line.toString(), fileVenue);
        if (trade != null && (isins == null || isins.contains(trade.key()))) {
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
