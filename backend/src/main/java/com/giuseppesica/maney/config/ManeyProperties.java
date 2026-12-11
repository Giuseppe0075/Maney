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
public record ManeyProperties(Registration registration, Login login, MarketData marketData) {

    public ManeyProperties {
        if (registration == null) registration = new Registration(List.of());
        if (login == null) login = new Login(5, Duration.ofMinutes(15));
        if (marketData == null) marketData = MarketData.defaults();
    }

    /** Registration is invite-only: only these emails may sign up. An empty list closes registration. */
    public record Registration(@DefaultValue List<String> allowedEmails) {

        public Registration {
            allowedEmails = allowedEmails == null
                    ? List.of()
                    : allowedEmails.stream()
                            .map(String::trim)
                            .filter(e -> !e.isEmpty())
                            .map(e -> e.toLowerCase(Locale.ROOT))
                            .toList();
        }

        public boolean isAllowed(String normalizedEmail) {
            return allowedEmails.contains(normalizedEmail);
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
     * {@code deutsche-boerse} (by ISIN) or {@code yahoo} (by symbol). History is loaded from {@code historyFrom} by
     * providers that have it. {@code maxDownloadsPerRefresh} and {@code requestSpacing} keep the free services happy:
     * at most that many Deutsche Börse files per refresh (a catch-up continues on the next refresh), requests to each
     * site at least that far apart.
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
            @DefaultValue("2s") Duration requestSpacing) {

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
                    Duration.ofSeconds(1));
        }
    }
}
