package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.config.ManeyProperties;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * When markets trade and when the ECB publishes, as pure functions of a {@link Clock}. Exchange holidays are ignored: on
 * a holiday the refresh simply finds an unchanged price.
 */
public final class MarketCalendar {

    /** The ECB publishes around 16:00 CET; the daily FX job runs at this time. */
    public static final LocalTime FX_PUBLICATION = LocalTime.of(16, 30);

    public static final Duration CLOSED_REFRESH_INTERVAL = Duration.ofHours(1);

    private final LocalTime open;
    private final LocalTime close;
    private final ZoneId zone;

    public MarketCalendar(LocalTime open, LocalTime close, ZoneId zone) {
        this.open = open;
        this.close = close;
        this.zone = zone;
    }

    public static MarketCalendar of(ManeyProperties.MarketData settings) {
        return new MarketCalendar(settings.marketOpen(), settings.marketClose(), settings.marketZone());
    }

    public ZoneId zone() {
        return zone;
    }

    /**
     * Whether the quote job should fetch now: always the first time, on every run while the market is open, and at
     * most once per {@link #CLOSED_REFRESH_INTERVAL} while it is closed.
     */
    public boolean isQuoteRefreshDue(Instant lastRefresh, Clock clock) {
        return lastRefresh == null
                || isOpen(clock)
                || !clock.instant().isBefore(lastRefresh.plus(CLOSED_REFRESH_INTERVAL));
    }

    /** Weekdays from {@code open} (inclusive) to {@code close} (exclusive), in the market zone. */
    public boolean isOpen(Clock clock) {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(zone));
        LocalTime time = now.toLocalTime();
        return isWeekday(now.toLocalDate()) && !time.isBefore(open) && time.isBefore(close);
    }

    public LocalDate today(Clock clock) {
        return LocalDate.now(clock.withZone(zone));
    }

    /**
     * The most recent day the ECB should have published rates for: today on a weekday after {@link #FX_PUBLICATION},
     * otherwise the previous weekday.
     */
    public LocalDate expectedFxDate(Clock clock) {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(zone));
        LocalDate day = now.toLocalDate();
        if (isWeekday(day) && !now.toLocalTime().isBefore(FX_PUBLICATION)) {
            return day;
        }
        do {
            day = day.minusDays(1);
        } while (!isWeekday(day));
        return day;
    }

    private static boolean isWeekday(LocalDate day) {
        return day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY;
    }
}
