package com.giuseppesica.maney.reporting.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** Month parameters of the reports ({@code yyyy-MM}). */
final class Months {

    private Months() {}

    /** The month, or null when {@code value} is null or blank; 400 when it is not {@code yyyy-MM}. */
    static YearMonth parse(String value, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return YearMonth.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new BadRequestException(name + " must be a month like 2026-01");
        }
    }

    /** Months from {@code from} to {@code to}, both included (0 when {@code to} is before {@code from}). */
    static long count(YearMonth from, YearMonth to) {
        return ChronoUnit.MONTHS.between(from, to) + 1;
    }

    /** 400 unless {@code from} ≤ {@code to} and the range has at most {@code max} months. */
    static void requireRange(YearMonth from, YearMonth to, int max) {
        if (from.isAfter(to)) {
            throw new BadRequestException("from must not be after to");
        }
        if (count(from, to) > max) {
            throw new BadRequestException("The range can span at most " + max + " months");
        }
    }

    static List<YearMonth> between(YearMonth from, YearMonth to) {
        List<YearMonth> months = new ArrayList<>();
        for (YearMonth m = from; !m.isAfter(to); m = m.plusMonths(1)) {
            months.add(m);
        }
        return months;
    }

    /** The day a month is valued at: its last day, or {@code today} for the current month. */
    static LocalDate valuationDate(YearMonth month, LocalDate today) {
        return month.equals(YearMonth.from(today)) ? today : month.atEndOfMonth();
    }
}
