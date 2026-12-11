package com.giuseppesica.maney.planning;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Fixes "now" at Friday 2026-12-11 12:00 in Rome for the planning integration tests. Every planning test imports this
 * same class, so they share one Spring context (and one database).
 */
@TestConfiguration(proxyBeanMethods = false)
public class PlanningTestClock {

    static final Instant NOW = Instant.parse("2026-12-11T11:00:00Z");

    @Bean
    @Primary
    Clock fixedClock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }
}
