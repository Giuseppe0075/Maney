package com.giuseppesica.maney.reporting.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Value of the investments at the end of each day (or ISO week), in EUR (docs/phase-7-analysis.md,
 * {@code GET /reports/portfolio-history}). {@code interval} is DAY or WEEK; days without a value are missing.
 */
public record PortfolioHistoryResponse(LocalDate from, LocalDate to, String interval, List<Point> points) {

    /** {@code invested} is the cost basis of the open positions; {@code estimated} when one is valued at a trade. */
    public record Point(LocalDate date, BigDecimal value, BigDecimal invested, boolean estimated) {}
}
