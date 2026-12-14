package com.giuseppesica.maney.reporting.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Month-end net worth in EUR (docs/phase-4-reporting.md, {@code GET /reports/net-worth/history}). */
public record NetWorthHistoryResponse(String currency, List<Month> months) {

    /** {@code month} is {@code yyyy-MM}; {@code date} is the day it is valued at (today for the current month). */
    public record Month(
            String month,
            LocalDate date,
            boolean partial,
            BigDecimal liquidity,
            BigDecimal investments,
            BigDecimal invested,
            BigDecimal gains,
            BigDecimal total,
            List<InstrumentValue> instruments,
            Reference reference) {}

    /** {@code value} is null when the position has no price at that date (not summed). */
    public record InstrumentValue(
            Long instrumentId, String name, BigDecimal quantity, BigDecimal value, boolean estimated) {}

    /** The sheet's own figures for the month. */
    public record Reference(BigDecimal liquidity, BigDecimal investments, BigDecimal invested, BigDecimal total) {}
}
