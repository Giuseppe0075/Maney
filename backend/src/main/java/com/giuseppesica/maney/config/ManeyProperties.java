package com.giuseppesica.maney.config;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Application settings under the {@code maney.*} prefix (see application.properties). */
@ConfigurationProperties(prefix = "maney")
public record ManeyProperties(Registration registration, Login login) {

    public ManeyProperties {
        if (registration == null) registration = new Registration(List.of());
        if (login == null) login = new Login(5, Duration.ofMinutes(15));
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
}
