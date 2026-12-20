package com.giuseppesica.maney.config;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Application settings under the {@code maney.*} prefix (see application.properties). */
@ConfigurationProperties(prefix = "maney")
public record ManeyProperties(Registration registration, Login login, MarketData marketData, Jev jev) {

    public ManeyProperties {
        if (registration == null) registration = new Registration(List.of(), List.of());
        if (login == null) login = new Login(5, Duration.ofMinutes(15));
        if (marketData == null) marketData = MarketData.defaults();
        if (jev == null) jev = Jev.defaults();
    }

    /**
     * Registration is invite-only: only these emails may sign up. An empty list closes registration. {@code demoEmails}
     * may sign up too: they are accounts for showing the app, whose data can be reset to made-up demo data.
     */
    public record Registration(
            @DefaultValue List<String> allowedEmails,
            @DefaultValue List<String> demoEmails) {

        public Registration {
            allowedEmails = normalize(allowedEmails);
            demoEmails = normalize(demoEmails);
        }

        private static List<String> normalize(List<String> emails) {
            return emails == null
                    ? List.of()
                    : emails.stream()
                            .map(String::trim)
                            .filter(e -> !e.isEmpty())
                            .map(e -> e.toLowerCase(Locale.ROOT))
                            .toList();
        }

        public boolean isAllowed(String normalizedEmail) {
            return allowedEmails.contains(normalizedEmail) || isDemo(normalizedEmail);
        }

        public boolean isDemo(String normalizedEmail) {
            return demoEmails.contains(normalizedEmail);
        }
    }

    /** Brute-force protection: after {@code maxFailedAttempts} wrong passwords, login is blocked for {@code lockoutDuration}. */
    public record Login(
            @DefaultValue("5") int maxFailedAttempts,
            @DefaultValue("15m") Duration lockoutDuration) {}

    /**
     * Prices and FX rates. {@code enabled=false} turns off every outbound call (tests, offline development). Quotes
     * refresh on demand, while someone has the app open: at most every {@code refreshInterval} while the market is open
     * (weekdays, {@code marketOpen}-{@code marketClose} in {@code marketZone}), at most hourly otherwise.
     * {@code priceProvider} is {@code google-finance} (Google Finance, then Deutsche Börse for the rest; by ISIN),
     * {@code deutsche-boerse} (by ISIN) or {@code yahoo} (by symbol). Daily price history is loaded from
     * {@code historyFrom}: from justETF for the ISIN providers, from Yahoo for {@code yahoo}.
     * {@code maxDownloadsPerRefresh} and {@code requestSpacing} keep the free services happy: at most that many Deutsche
     * Börse files per refresh (a catch-up continues on the next refresh), requests to each site at least that far apart
     * (justETF's price history and fund pages share one pace). {@code refreshCron} (in {@code marketZone}) is the hourly run during market hours that
     * keeps quotes and each day's close current even when nobody opens the app (see {@code ScheduledRefreshJob});
     * {@code -} turns it off.
     */
    public record MarketData(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("google-finance") String priceProvider,
            @DefaultValue("60s") Duration refreshInterval,
            @DefaultValue("08:00") LocalTime marketOpen,
            @DefaultValue("22:00") LocalTime marketClose,
            @DefaultValue("Europe/Rome") ZoneId marketZone,
            @DefaultValue("2024-01-01") LocalDate historyFrom,
            @DefaultValue("12") int maxDownloadsPerRefresh,
            @DefaultValue("5s") Duration requestSpacing,
            @DefaultValue(DEFAULT_REFRESH_CRON) String refreshCron) {

        public static final String DEFAULT_REFRESH_CRON = "0 30 8-22 * * MON-FRI";

        public MarketData {
            // An empty environment variable means the default.
            refreshCron = refreshCron == null || refreshCron.isBlank() ? DEFAULT_REFRESH_CRON : refreshCron.trim();
        }

        static MarketData defaults() {
            return new MarketData(
                    true,
                    "google-finance",
                    Duration.ofSeconds(60),
                    LocalTime.of(8, 0),
                    LocalTime.of(22, 0),
                    ZoneId.of("Europe/Rome"),
                    LocalDate.of(2024, 1, 1),
                    30,
                    Duration.ofSeconds(1),
                    DEFAULT_REFRESH_CRON);
        }
    }

    /**
     * Category suggestions for bank imports from TypeSafe's Jev through OpenRouter (docs/jev-suggestions.md). Used only
     * when {@code apiKey} (an OpenRouter key, from the environment only) is set. {@code url} is the full endpoint,
     * POSTed as is; {@code timeout} is per request; at most {@code concurrency} requests run at a time; no request is
     * started after {@code deadline} from the start of a call.
     */
    public record Jev(
            @DefaultValue("") String apiKey,
            @DefaultValue(DEFAULT_URL) String url,
            @DefaultValue(DEFAULT_MODEL) String model,
            @DefaultValue("20s") Duration timeout,
            @DefaultValue("6") int concurrency,
            @DefaultValue("90s") Duration deadline) {

        public static final String DEFAULT_URL = "https://openrouter.ai/api/alpha/decisions";
        public static final String DEFAULT_MODEL = "~typesafe/jev-latest";

        public Jev {
            apiKey = apiKey == null ? "" : apiKey.trim();
            // An empty environment variable (docker compose passes them through) means the default.
            url = url == null || url.isBlank() ? DEFAULT_URL : url.trim();
            model = model == null || model.isBlank() ? DEFAULT_MODEL : model.trim();
            if (timeout == null) timeout = Duration.ofSeconds(20);
            if (concurrency < 1) concurrency = 1;
            if (deadline == null) deadline = Duration.ofSeconds(90);
        }

        static Jev defaults() {
            return new Jev("", DEFAULT_URL, DEFAULT_MODEL, Duration.ofSeconds(20), 6, Duration.ofSeconds(90));
        }

        public boolean configured() {
            return !apiKey.isEmpty();
        }

        /** Without the key. */
        @Override
        public String toString() {
            return "Jev[configured=" + configured() + ", url=" + url + ", model=" + model + ", timeout=" + timeout
                    + ", concurrency=" + concurrency + ", deadline=" + deadline + "]";
        }
    }
}
