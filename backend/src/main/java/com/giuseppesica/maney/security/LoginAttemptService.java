package com.giuseppesica.maney.security;

import com.giuseppesica.maney.config.ManeyProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * Counts failed logins per email and blocks further attempts for a while after too many failures.
 * In memory on purpose: Maney runs as a single instance, and a restart simply resets the counters.
 */
@Service
public class LoginAttemptService {

    private record Attempts(int failures, Instant lockedUntil) {}

    private final Map<String, Attempts> attemptsByEmail = new ConcurrentHashMap<>();
    private final ManeyProperties.Login settings;
    private final Clock clock;

    public LoginAttemptService(ManeyProperties properties, Clock clock) {
        this.settings = properties.login();
        this.clock = clock;
    }

    public boolean isLocked(String email) {
        Attempts attempts = attemptsByEmail.get(email);
        return attempts != null
                && attempts.lockedUntil() != null
                && clock.instant().isBefore(attempts.lockedUntil());
    }

    public void recordFailure(String email) {
        attemptsByEmail.compute(email, (key, current) -> {
            int failures = (current == null || isExpiredLock(current)) ? 1 : current.failures() + 1;
            Instant lockedUntil =
                    failures >= settings.maxFailedAttempts() ? clock.instant().plus(settings.lockoutDuration()) : null;
            return new Attempts(failures, lockedUntil);
        });
    }

    public void recordSuccess(String email) {
        attemptsByEmail.remove(email);
    }

    private boolean isExpiredLock(Attempts attempts) {
        return attempts.lockedUntil() != null && !clock.instant().isBefore(attempts.lockedUntil());
    }
}
