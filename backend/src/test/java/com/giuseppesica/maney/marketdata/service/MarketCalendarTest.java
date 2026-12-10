package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class MarketCalendarTest {

    private static final ZoneId ROME = ZoneId.of("Europe/Rome");
    private final MarketCalendar calendar = new MarketCalendar(LocalTime.of(8, 0), LocalTime.of(22, 0), ROME);

    /** A clock at this local time in Rome, expressed in UTC like the application's clock. */
    private static Clock rome(String localDateTime) {
        Instant instant = LocalDateTime.parse(localDateTime).atZone(ROME).toInstant();
        return Clock.fixed(instant, ZoneOffset.UTC);
    }

    @Test
    void openOnWeekdaysBetweenOpenAndClose() {
        assertThat(calendar.isOpen(rome("2026-12-09T08:00"))).isTrue(); // Wednesday, opening time included
        assertThat(calendar.isOpen(rome("2026-12-09T21:59"))).isTrue();
        assertThat(calendar.isOpen(rome("2026-12-09T07:59"))).isFalse();
        assertThat(calendar.isOpen(rome("2026-12-09T22:00"))).isFalse(); // closing time excluded
        assertThat(calendar.isOpen(rome("2026-12-11T12:00"))).isTrue(); // Friday
        assertThat(calendar.isOpen(rome("2026-12-12T12:00"))).isFalse(); // Saturday
        assertThat(calendar.isOpen(rome("2026-12-13T12:00"))).isFalse(); // Sunday
    }

    @Test
    void usesTheMarketZoneIncludingSummerTime() {
        // 06:30 UTC is 08:30 in Rome in July (CEST) but 07:30 in December (CET).
        assertThat(calendar.isOpen(Clock.fixed(Instant.parse("2026-07-01T06:30:00Z"), ZoneOffset.UTC)))
                .isTrue();
        assertThat(calendar.isOpen(Clock.fixed(Instant.parse("2026-12-09T06:30:00Z"), ZoneOffset.UTC)))
                .isFalse();
        // Friday 23:30 UTC is already Saturday in Rome.
        assertThat(calendar.today(Clock.fixed(Instant.parse("2026-12-11T23:30:00Z"), ZoneOffset.UTC)))
                .isEqualTo(LocalDate.of(2026, 12, 12));
    }

    @Test
    void quotesAreStaleAfterTheIntervalWhileOpenAndAfterAnHourWhileClosed() {
        Duration interval = Duration.ofSeconds(60);
        Clock open = rome("2026-12-09T10:00");
        Clock closed = rome("2026-12-09T23:00");

        assertThat(calendar.isQuoteRefreshDue(null, interval, closed)).isTrue(); // never fetched
        assertThat(calendar.isQuoteRefreshDue(open.instant().minusSeconds(59), interval, open))
                .isFalse();
        assertThat(calendar.isQuoteRefreshDue(open.instant().minusSeconds(60), interval, open))
                .isTrue();
        assertThat(calendar.isQuoteRefreshDue(closed.instant().minusSeconds(30 * 60), interval, closed))
                .isFalse();
        assertThat(calendar.isQuoteRefreshDue(closed.instant().minusSeconds(60 * 60), interval, closed))
                .isTrue();
    }

    @Test
    void expectsTodaysFxRatesOnlyAfterPublication() {
        assertThat(calendar.expectedFxDate(rome("2026-12-07T10:00"))) // Monday morning: Friday's
                .isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(calendar.expectedFxDate(rome("2026-12-07T16:30"))).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(calendar.expectedFxDate(rome("2026-12-09T09:00"))).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(calendar.expectedFxDate(rome("2026-12-12T18:00"))) // Saturday
                .isEqualTo(LocalDate.of(2026, 12, 11));
        assertThat(calendar.expectedFxDate(rome("2026-12-13T18:00"))) // Sunday
                .isEqualTo(LocalDate.of(2026, 12, 11));
    }
}
