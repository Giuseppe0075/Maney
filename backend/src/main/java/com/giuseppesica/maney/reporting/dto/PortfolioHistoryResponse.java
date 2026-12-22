package com.giuseppesica.maney.reporting.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Value of the investments at the end of each day (or ISO week), or during one session for 1D, in EUR
 * (docs/phase-7-analysis.md, {@code GET /reports/portfolio-history}). {@code interval} is INTRADAY, DAY or WEEK; a DAY
 * range up to a month also has points within the days that have intraday quotes. Points without a value are missing. {@code session} is the whole trading day of INTRADAY points, which may not be over yet;
 * null otherwise.
 */
public record PortfolioHistoryResponse(
        LocalDate from, LocalDate to, String interval, Session session, List<Point> points) {

    public record Session(Instant opensAt, Instant closesAt) {}

    /**
     * {@code invested} is the cost basis of the open positions; {@code estimated} when one is valued at a trade.
     * {@code at} is the moment of a point within a day ({@code date}), null for the end of a day.
     * {@code gain} is what the investments earned from the start of the range up to the point, without the money put in
     * or taken out, and {@code returnOnInvested} that gain over the money put in (a fraction), as in
     * {@code /reports/performance}; null when the value at the start is unknown. {@code bought} adds up the buys since
     * the start, fees included, so the gain between two points can be related to the money put in too.
     */
    public record Point(
            LocalDate date,
            Instant at,
            BigDecimal value,
            BigDecimal invested,
            boolean estimated,
            BigDecimal gain,
            BigDecimal returnOnInvested,
            BigDecimal bought) {}
}
