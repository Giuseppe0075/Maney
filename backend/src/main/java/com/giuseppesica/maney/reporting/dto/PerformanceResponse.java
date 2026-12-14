package com.giuseppesica.maney.reporting.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Investment performance in EUR (docs/phase-4-reporting.md, {@code GET /reports/performance}). */
public record PerformanceResponse(
        LocalDate asOf, String currency, boolean refreshing, Total total, List<InstrumentPerformance> instruments) {

    public PerformanceResponse withRefreshing(boolean refreshing) {
        return new PerformanceResponse(asOf, currency, refreshing, total, instruments);
    }

    /** {@code periods} keyed 1D, 1W, 1M, YTD, 1Y, ALL, in that order. */
    public record Total(
            Map<String, Period> periods,
            BigDecimal grossGain,
            BigDecimal netGain,
            BigDecimal realizedGain,
            BigDecimal realizedTaxes,
            BigDecimal estimatedTax) {}

    /** Without a quote, {@code endValue} and every gain are null. */
    public record InstrumentPerformance(
            Long instrumentId,
            String name,
            String isin,
            boolean open,
            Map<String, Period> periods,
            BigDecimal grossGain,
            BigDecimal netGain,
            BigDecimal realizedGain,
            BigDecimal realizedTaxes,
            BigDecimal estimatedTax) {}

    /** Percentages ({@code gainPct}, {@code twr}, {@code xirr}) are fractions with 4 decimals. */
    public record Period(
            LocalDate from,
            BigDecimal startValue,
            BigDecimal endValue,
            BigDecimal netFlow,
            BigDecimal gain,
            BigDecimal gainPct,
            BigDecimal twr,
            BigDecimal xirr) {}
}
