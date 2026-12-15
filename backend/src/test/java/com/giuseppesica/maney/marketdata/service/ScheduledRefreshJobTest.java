package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.config.ManeyProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.support.CronExpression;

/** The startup catch-up decision of the daily close run, with fixed clocks. */
class ScheduledRefreshJobTest {

    private static final ZoneId ROME = ZoneId.of("Europe/Rome");
    /** Once a weekday after the close: the moments below are easy to read. */
    private static final CronExpression WEEKDAYS = CronExpression.parse("0 30 22 * * MON-FRI");

    private static final CronExpression HOURLY = CronExpression.parse(ManeyProperties.MarketData.DEFAULT_REFRESH_CRON);
    private final MarketCalendar calendar = new MarketCalendar(LocalTime.of(8, 0), LocalTime.of(22, 0), ROME);

    private static Instant rome(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(ROME).toInstant();
    }

    /** A clock at this local time in Rome, expressed in UTC like the application's clock. */
    private static Clock clock(String localDateTime) {
        return Clock.fixed(rome(localDateTime), ZoneOffset.UTC);
    }

    private boolean due(String now, String newestFetch) {
        return ScheduledRefreshJob.catchUpDue(
                WEEKDAYS, calendar, newestFetch == null ? null : rome(newestFetch), clock(now));
    }

    @Test
    void aWeekdayAfterTheRunWithAnOlderFetchCatchesUp() {
        // Tuesday 23:00, last quote fetched at 18:00: the server was off at 22:30.
        assertThat(due("2026-12-15T23:00", "2026-12-15T18:00")).isTrue();
        assertThat(due("2026-12-15T23:00", null)).isTrue();
    }

    @Test
    void aFetchAtOrAfterTheRunNeedsNoCatchUp() {
        assertThat(due("2026-12-15T23:00", "2026-12-15T22:31")).isFalse();
        assertThat(due("2026-12-15T23:00", "2026-12-15T22:30")).isFalse();
    }

    @Test
    void beforeTodaysRunThePreviousTradingDayCounts() {
        // Tuesday 10:00: Monday 22:30 is the latest moment.
        assertThat(ScheduledRefreshJob.lastScheduledMoment(WEEKDAYS, calendar, clock("2026-12-15T10:00")))
                .contains(rome("2026-12-14T22:30"));
        assertThat(due("2026-12-15T10:00", "2026-12-14T23:00")).isFalse();
        assertThat(due("2026-12-15T10:00", "2026-12-14T21:00")).isTrue();
    }

    @Test
    void onTheWeekendFridaysRunCounts() {
        assertThat(ScheduledRefreshJob.lastScheduledMoment(WEEKDAYS, calendar, clock("2026-12-19T12:00")))
                .contains(rome("2026-12-18T22:30"));
        assertThat(due("2026-12-19T12:00", "2026-12-18T20:00")).isTrue(); // Saturday, Friday's run missed
        assertThat(due("2026-12-19T12:00", "2026-12-18T22:45")).isFalse();
        assertThat(due("2026-12-21T09:00", "2026-12-18T22:45")).isFalse(); // Monday morning
    }

    @Test
    void aCronThatAlsoFiresOnWeekendsStillCountsOnlyTradingDays() {
        CronExpression everyDay = CronExpression.parse("0 30 22 * * *");
        assertThat(ScheduledRefreshJob.lastScheduledMoment(everyDay, calendar, clock("2026-12-20T23:00")))
                .contains(rome("2026-12-18T22:30"));
    }

    @Test
    void theDefaultRunsEveryHourOfMarketHours() {
        // Tuesday 10:45: the 10:30 run is the latest; a fetch at 09:00 means it was missed.
        assertThat(ScheduledRefreshJob.lastScheduledMoment(HOURLY, calendar, clock("2026-12-15T10:45")))
                .contains(rome("2026-12-15T10:30"));
        assertThat(ScheduledRefreshJob.catchUpDue(
                        HOURLY, calendar, rome("2026-12-15T09:00"), clock("2026-12-15T10:45")))
                .isTrue();
        assertThat(ScheduledRefreshJob.catchUpDue(
                        HOURLY, calendar, rome("2026-12-15T10:31"), clock("2026-12-15T10:45")))
                .isFalse();
        // Tuesday 07:00: Monday's 22:30 run, after the close, is the latest.
        assertThat(ScheduledRefreshJob.lastScheduledMoment(HOURLY, calendar, clock("2026-12-15T07:00")))
                .contains(rome("2026-12-14T22:30"));
    }

    @Test
    void aDashTurnsTheJobOff() {
        ManeyProperties.MarketData settings = new ManeyProperties.MarketData(
                true,
                "google-finance",
                Duration.ofSeconds(60),
                LocalTime.of(8, 0),
                LocalTime.of(22, 0),
                ROME,
                LocalDate.of(2024, 1, 1),
                12,
                Duration.ofSeconds(2),
                "-");
        ScheduledRefreshJob job = new ScheduledRefreshJob(
                null,
                null,
                null,
                null,
                null,
                new ManeyProperties(null, null, settings, null),
                clock("2026-12-15T23:00"));

        assertThat(job.cronExpression()).isNull();
    }

    @Test
    void theMomentIsInTheMarketZoneIncludingSummerTime() {
        // 22:30 in Rome in July is 20:30 UTC.
        assertThat(ScheduledRefreshJob.lastScheduledMoment(WEEKDAYS, calendar, clock("2026-07-01T23:00")))
                .contains(Instant.parse("2026-07-01T20:30:00Z"));
    }
}
