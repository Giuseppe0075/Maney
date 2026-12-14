package com.giuseppesica.maney.reporting.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

/**
 * Modified Dietz return of a period: {@code gain / (startValue + Σ flowᵢ × wᵢ)}, where {@code gain = endValue −
 * startValue − Σ flowᵢ} and {@code wᵢ} is the share of the period left after the flow (days from the flow to the end,
 * over the days in the period). Flows are signed from the portfolio's side: money put in is positive.
 */
public final class ModifiedDietz {

    private static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    private ModifiedDietz() {}

    /** The return, or empty when the period has no days, the end value is unknown or the denominator is ≤ 0. */
    public static Optional<BigDecimal> rate(
            LocalDate from, LocalDate to, BigDecimal startValue, BigDecimal endValue, List<DatedAmount> flows) {
        long days = ChronoUnit.DAYS.between(from, to);
        if (days <= 0 || startValue == null || endValue == null) {
            return Optional.empty();
        }
        BigDecimal netFlow = BigDecimal.ZERO;
        BigDecimal weighted = BigDecimal.ZERO;
        BigDecimal periodDays = BigDecimal.valueOf(days);
        for (DatedAmount flow : flows) {
            netFlow = netFlow.add(flow.amount());
            BigDecimal left = BigDecimal.valueOf(ChronoUnit.DAYS.between(flow.date(), to));
            weighted = weighted.add(flow.amount().multiply(left).divide(periodDays, PRECISION));
        }
        BigDecimal denominator = startValue.add(weighted);
        if (denominator.signum() <= 0) {
            return Optional.empty();
        }
        BigDecimal gain = endValue.subtract(startValue).subtract(netFlow);
        return Optional.of(gain.divide(denominator, PRECISION));
    }
}
