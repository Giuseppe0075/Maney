package com.giuseppesica.maney.reporting.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;

/**
 * Cumulative time-weighted return: the product of the sub-periods' growth factors, minus one. The period is split
 * around every trade date's trades, so that a sub-period with flows holds nothing but them.
 *
 * <p>Each sub-period's return is {@code (endValue + outflow) / (startValue + inflow) − 1}: money put in (buys) is added
 * at its start, money taken out (sells) at its end, since with a sell at the start selling a whole position would read
 * as a −100% sub-period. A buy at the end of a long sub-period would dilute the growth before it.
 */
public final class TimeWeightedReturn {

    private static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    private TimeWeightedReturn() {}

    /**
     * One sub-period: {@code inflow} is the money put in at its start (buys, with fees), {@code outflow} the money taken
     * out at its end (sells, net of fees and taxes), both ≥ 0. Values null mean there is no value.
     */
    public record SubPeriod(BigDecimal startValue, BigDecimal inflow, BigDecimal endValue, BigDecimal outflow) {}

    /**
     * The return, or empty when a sub-period has no value or a non-positive base, or when nothing was invested in any
     * sub-period. Sub-periods with nothing invested and nothing at the end are skipped.
     */
    public static Optional<BigDecimal> of(List<SubPeriod> subPeriods) {
        BigDecimal growth = BigDecimal.ONE;
        boolean invested = false;
        for (SubPeriod p : subPeriods) {
            if (p.startValue() == null || p.endValue() == null) {
                return Optional.empty();
            }
            BigDecimal base = p.startValue().add(p.inflow());
            BigDecimal end = p.endValue().add(p.outflow());
            if (base.signum() == 0 && end.signum() == 0) {
                continue;
            }
            if (base.signum() <= 0) {
                return Optional.empty();
            }
            growth = growth.multiply(end.divide(base, PRECISION), PRECISION);
            invested = true;
        }
        return invested ? Optional.of(growth.subtract(BigDecimal.ONE)) : Optional.empty();
    }
}
