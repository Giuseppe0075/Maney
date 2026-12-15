package com.giuseppesica.maney.reporting.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Value of the investments at the end of each day (or ISO week), or during one session for 1D, in EUR
 * (docs/phase-7-analysis.md, {@code GET /reports/portfolio-history}). {@code interval} is INTRADAY, DAY or WEEK; points
 * without a value are missing.
 */
public record PortfolioHistoryResponse(LocalDate from, LocalDate to, String interval, List<Point> points) {

    /**
     * {@code invested} is the cost basis of the open positions; {@code estimated} when one is valued at a trade.
     * {@code at} is the moment of an INTRADAY point (then {@code date} is the session day), null otherwise.
     */
    public record Point(LocalDate date, Instant at, BigDecimal value, BigDecimal invested, boolean estimated) {

        public Point(LocalDate date, BigDecimal value, BigDecimal invested, boolean estimated) {
            this(date, null, value, invested, estimated);
        }
    }
}
