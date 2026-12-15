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

    /**
     * {@code periods} keyed 1D, 1W, 1M, YTD, 1Y, ALL, in that order. Like the gains, {@code fees} (paid on every trade
     * since the first, already inside the gains) covers the instruments that have a value today. {@code estimatedTax},
     * {@code offsettableLosses} and {@code lossTaxCredit} are those of {@code /holdings} (the Italian rules of
     * docs/phase-3-investments.md, "Estimated tax"); the last two are always present and at least 0.
     */
    public record Total(
            Map<String, Period> periods,
            BigDecimal grossGain,
            BigDecimal netGain,
            BigDecimal realizedGain,
            BigDecimal realizedTaxes,
            BigDecimal estimatedTax,
            BigDecimal fees,
            BigDecimal offsettableLosses,
            BigDecimal lossTaxCredit) {}

    /** Without a quote, {@code endValue} and every gain are null; {@code fees} is always known. */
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
            BigDecimal estimatedTax,
            BigDecimal fees) {}

    /**
     * Percentages ({@code returnOnInvested}, {@code gainPct}, {@code twr}, {@code xirr}) are fractions with 4 decimals.
     * {@code returnOnInvested} is the gain over the money put in (start value plus buys), so it has the gain's sign.
     */
    public record Period(
            LocalDate from,
            BigDecimal startValue,
            BigDecimal endValue,
            BigDecimal netFlow,
            BigDecimal gain,
            BigDecimal returnOnInvested,
            BigDecimal gainPct,
            BigDecimal twr,
            BigDecimal xirr) {}
}
