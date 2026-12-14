package com.giuseppesica.maney.planning.service;

import com.giuseppesica.maney.planning.model.ScheduleType;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Optional;

/**
 * The dates a recurring template falls on, between {@code startOn} and {@code endOn} (both included, {@code endOn}
 * optional). A day of month past the month's end is clamped to its last day (31 → 30 April, 28 or 29 February).
 * {@code EVERY_N_MONTHS} counts its months from the month of {@code startOn}.
 */
public record Schedule(
        ScheduleType type,
        Integer dayOfMonth,
        DayOfWeek dayOfWeek,
        Integer month,
        Integer intervalMonths,
        LocalDate startOn,
        LocalDate endOn) {

    /** The first occurrence on or after {@code date} (and on or after {@code startOn}); empty past {@code endOn}. */
    public Optional<LocalDate> firstOnOrAfter(LocalDate date) {
        LocalDate base = date.isBefore(startOn) ? startOn : date;
        LocalDate candidate = switch (type) {
            case MONTHLY -> {
                LocalDate d = clamped(YearMonth.from(base), dayOfMonth);
                yield d.isBefore(base) ? clamped(YearMonth.from(base).plusMonths(1), dayOfMonth) : d;
            }
            case WEEKLY -> base.with(TemporalAdjusters.nextOrSame(dayOfWeek));
            case YEARLY -> {
                LocalDate d = clamped(YearMonth.of(base.getYear(), month), dayOfMonth);
                yield d.isBefore(base) ? clamped(YearMonth.of(base.getYear() + 1, month), dayOfMonth) : d;
            }
            case EVERY_N_MONTHS -> {
                YearMonth anchor = YearMonth.from(startOn);
                long months = anchor.until(YearMonth.from(base), ChronoUnit.MONTHS);
                long k = Math.ceilDiv(months, intervalMonths);
                LocalDate d = clamped(anchor.plusMonths(k * intervalMonths), dayOfMonth);
                yield d.isBefore(base) ? clamped(anchor.plusMonths((k + 1) * intervalMonths), dayOfMonth) : d;
            }
        };
        return endOn != null && candidate.isAfter(endOn) ? Optional.empty() : Optional.of(candidate);
    }

    /** The occurrence after {@code occurrence}. */
    public Optional<LocalDate> after(LocalDate occurrence) {
        return firstOnOrAfter(occurrence.plusDays(1));
    }

    /** Whether the template falls on {@code date}. */
    public boolean fallsOn(LocalDate date) {
        return firstOnOrAfter(date).filter(date::equals).isPresent();
    }

    private static LocalDate clamped(YearMonth month, int day) {
        return month.atDay(Math.min(day, month.lengthOfMonth()));
    }
}
