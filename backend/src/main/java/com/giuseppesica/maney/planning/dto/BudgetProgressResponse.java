package com.giuseppesica.maney.planning.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Progress of the budgets that cover {@code month} ({@code yyyy-MM}), in EUR. {@code elapsedDays} is the days of the
 * month gone by: all of them for a past month, today's day for the current one, 0 for a future one.
 */
public record BudgetProgressResponse(
        String month, String currency, int daysInMonth, int elapsedDays, List<Item> budgets) {

    public enum Status {
        OK,
        /** At least 80% spent, or the projection exceeds the budget. */
        WARNING,
        /** More spent than budgeted. */
        OVER
    }

    /**
     * {@code amount}: the monthly amount; {@code carriedOver}: what rollover adds (negative when last month was
     * overspent; 0 without rollover); {@code budget} = amount + carriedOver. {@code spent}: the counted expenses of the
     * category and its subcategories, net of counted incomes on them, as in {@code /reports/cash-flow}.
     * {@code remaining} = budget − spent. {@code pct} = spent / budget as a fraction with 4 decimals (null when the
     * budget is not positive). {@code projected} = spent / elapsed days × days in the month (= spent for past and
     * future months).
     */
    public record Item(
            Long budgetId,
            Long categoryId,
            String name,
            String emoji,
            BigDecimal amount,
            BigDecimal carriedOver,
            BigDecimal budget,
            BigDecimal spent,
            BigDecimal remaining,
            BigDecimal pct,
            BigDecimal projected,
            Status status) {}
}
