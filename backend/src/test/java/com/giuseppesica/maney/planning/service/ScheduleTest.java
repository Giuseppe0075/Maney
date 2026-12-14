package com.giuseppesica.maney.planning.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.planning.model.ScheduleType;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ScheduleTest {

    private static LocalDate d(String date) {
        return LocalDate.parse(date);
    }

    /** The first {@code n} occurrences (fewer if the schedule ends). */
    private static List<LocalDate> occurrences(Schedule schedule, int n) {
        List<LocalDate> dates = new ArrayList<>();
        Optional<LocalDate> next = schedule.firstOnOrAfter(schedule.startOn());
        while (next.isPresent() && dates.size() < n) {
            dates.add(next.get());
            next = schedule.after(next.get());
        }
        return dates;
    }

    private static Schedule monthly(int day, String start, String end) {
        return new Schedule(ScheduleType.MONTHLY, day, null, null, null, d(start), end == null ? null : d(end));
    }

    @Test
    void monthlyOn31stClampsToTheEndOfShorterMonths() {
        assertThat(occurrences(monthly(31, "2024-01-01", null), 5))
                .containsExactly(d("2024-01-31"), d("2024-02-29"), d("2024-03-31"), d("2024-04-30"), d("2024-05-31"));
        assertThat(occurrences(monthly(31, "2025-01-15", null), 3))
                .containsExactly(d("2025-01-31"), d("2025-02-28"), d("2025-03-31"));
    }

    @Test
    void monthlyClampingDoesNotDriftAfterFebruary() {
        // The 30th stays the 30th after February's 28th.
        assertThat(occurrences(monthly(30, "2025-02-01", null), 3))
                .containsExactly(d("2025-02-28"), d("2025-03-30"), d("2025-04-30"));
    }

    @Test
    void monthlyStartsInTheNextMonthWhenTheDayHasPassed() {
        assertThat(monthly(5, "2026-12-11", null).firstOnOrAfter(d("2026-12-11")))
                .contains(d("2027-01-05"));
        assertThat(monthly(5, "2026-12-05", null).firstOnOrAfter(d("2026-12-01")))
                .contains(d("2026-12-05"));
    }

    @Test
    void endDateIsIncludedAndStopsTheSchedule() {
        Schedule schedule = monthly(15, "2026-01-01", "2026-03-15");
        assertThat(occurrences(schedule, 10)).containsExactly(d("2026-01-15"), d("2026-02-15"), d("2026-03-15"));
        assertThat(schedule.after(d("2026-03-15"))).isEmpty();
        assertThat(monthly(15, "2026-01-01", "2026-03-14").after(d("2026-02-15")))
                .isEmpty();
    }

    @Test
    void weeklyFallsOnTheDayOfWeek() {
        Schedule schedule =
                new Schedule(ScheduleType.WEEKLY, null, DayOfWeek.MONDAY, null, null, d("2026-12-02"), null);
        assertThat(occurrences(schedule, 3)).containsExactly(d("2026-12-07"), d("2026-12-14"), d("2026-12-21"));
        Schedule fromMonday =
                new Schedule(ScheduleType.WEEKLY, null, DayOfWeek.MONDAY, null, null, d("2026-12-07"), null);
        assertThat(fromMonday.firstOnOrAfter(d("2026-12-07"))).contains(d("2026-12-07"));
    }

    @Test
    void yearlyOnFebruary29thFallsOnThe28thInCommonYears() {
        Schedule schedule = new Schedule(ScheduleType.YEARLY, 29, null, 2, null, d("2027-01-01"), null);
        assertThat(occurrences(schedule, 3)).containsExactly(d("2027-02-28"), d("2028-02-29"), d("2029-02-28"));
    }

    @Test
    void yearlyStartsNextYearWhenThisYearsDateHasPassed() {
        Schedule schedule = new Schedule(ScheduleType.YEARLY, 10, null, 3, null, d("2026-12-11"), null);
        assertThat(schedule.firstOnOrAfter(d("2026-12-11"))).contains(d("2027-03-10"));
    }

    @Test
    void everyNMonthsCountsFromTheStartMonth() {
        Schedule quarterly = new Schedule(ScheduleType.EVERY_N_MONTHS, 15, null, null, 3, d("2026-01-10"), null);
        assertThat(occurrences(quarterly, 4))
                .containsExactly(d("2026-01-15"), d("2026-04-15"), d("2026-07-15"), d("2026-10-15"));
        // From a date in between, the next one on the schedule (not three months after that date).
        assertThat(quarterly.firstOnOrAfter(d("2026-05-01"))).contains(d("2026-07-15"));
        assertThat(quarterly.firstOnOrAfter(d("2026-04-16"))).contains(d("2026-07-15"));
    }

    @Test
    void everyNMonthsSkipsTheStartMonthWhenItsDayIsBeforeTheStart() {
        Schedule schedule = new Schedule(ScheduleType.EVERY_N_MONTHS, 31, null, null, 6, d("2026-01-31"), null);
        assertThat(occurrences(schedule, 3)).containsExactly(d("2026-01-31"), d("2026-07-31"), d("2027-01-31"));
        Schedule late = new Schedule(ScheduleType.EVERY_N_MONTHS, 10, null, null, 2, d("2026-01-20"), null);
        assertThat(occurrences(late, 3)).containsExactly(d("2026-03-10"), d("2026-05-10"), d("2026-07-10"));
        Schedule clamped = new Schedule(ScheduleType.EVERY_N_MONTHS, 31, null, null, 1, d("2026-01-01"), null);
        assertThat(occurrences(clamped, 3)).containsExactly(d("2026-01-31"), d("2026-02-28"), d("2026-03-31"));
    }

    @Test
    void fallsOnOnlyItsOwnDatesWithinStartAndEnd() {
        Schedule schedule = monthly(31, "2026-02-01", "2026-06-30");
        assertThat(schedule.fallsOn(d("2026-02-28"))).isTrue();
        assertThat(schedule.fallsOn(d("2026-04-30"))).isTrue();
        assertThat(schedule.fallsOn(d("2026-04-29"))).isFalse();
        assertThat(schedule.fallsOn(d("2026-01-31"))).isFalse();
        assertThat(schedule.fallsOn(d("2026-07-31"))).isFalse();
    }
}
