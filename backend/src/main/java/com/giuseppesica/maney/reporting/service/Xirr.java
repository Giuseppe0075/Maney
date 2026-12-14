package com.giuseppesica.maney.reporting.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Money-weighted annualized return: the rate r for which the cash flows, discounted by (1 + r)^(days / 365) from the
 * first flow's date, sum to zero. Flows are signed from the investor's side: money put in is negative, money taken
 * out (and the final value) positive.
 *
 * <p>Newton's method from 10%, falling back to bisection over [{@value #LOWER}, {@value #UPPER}] when Newton leaves
 * that interval, stalls or does not converge. The root search runs in {@code double}: the result is a rate, rounded to
 * 4 decimals by the caller, and the amounts are only weights for it.
 */
public final class Xirr {

    static final double LOWER = -0.9999;
    static final double UPPER = 10;
    private static final double GUESS = 0.1;
    private static final int MAX_NEWTON = 100;
    private static final int MAX_BISECTION = 300;
    private static final double RATE_TOLERANCE = 1e-12;
    // Relative to the sum of the absolute flows, so the check does not depend on the size of the portfolio.
    private static final double VALUE_TOLERANCE = 1e-10;

    private Xirr() {}

    /**
     * The rate, or empty with fewer than two non-zero flows, without both a negative and a positive flow, or when no
     * root is found in the interval.
     */
    public static Optional<BigDecimal> rate(List<DatedAmount> flows) {
        List<DatedAmount> nonZero =
                flows.stream().filter(f -> f.amount().signum() != 0).toList();
        if (nonZero.size() < 2
                || nonZero.stream().noneMatch(f -> f.amount().signum() < 0)
                || nonZero.stream().noneMatch(f -> f.amount().signum() > 0)) {
            return Optional.empty();
        }
        LocalDate start = nonZero.stream()
                .map(DatedAmount::date)
                .min(Comparator.naturalOrder())
                .orElseThrow();
        int n = nonZero.size();
        double[] amounts = new double[n];
        double[] years = new double[n];
        double scale = 0;
        for (int i = 0; i < n; i++) {
            amounts[i] = nonZero.get(i).amount().doubleValue();
            years[i] = ChronoUnit.DAYS.between(start, nonZero.get(i).date()) / 365.0;
            scale += Math.abs(amounts[i]);
        }
        double tolerance = VALUE_TOLERANCE * scale;
        Double root = newton(amounts, years, tolerance);
        if (root == null) {
            root = bisection(amounts, years, tolerance);
        }
        return root == null ? Optional.empty() : Optional.of(BigDecimal.valueOf(root));
    }

    private static Double newton(double[] amounts, double[] years, double tolerance) {
        double r = GUESS;
        for (int i = 0; i < MAX_NEWTON; i++) {
            double value = npv(amounts, years, r);
            if (Math.abs(value) <= tolerance) {
                return r;
            }
            double slope = derivative(amounts, years, r);
            if (slope == 0 || !Double.isFinite(slope) || !Double.isFinite(value)) {
                return null;
            }
            double next = r - value / slope;
            if (!Double.isFinite(next) || next < LOWER || next > UPPER) {
                return null;
            }
            if (Math.abs(next - r) <= RATE_TOLERANCE) {
                return Math.abs(npv(amounts, years, next)) <= tolerance ? next : null;
            }
            r = next;
        }
        return null;
    }

    private static Double bisection(double[] amounts, double[] years, double tolerance) {
        double low = LOWER;
        double high = UPPER;
        double valueLow = npv(amounts, years, low);
        double valueHigh = npv(amounts, years, high);
        if (!Double.isFinite(valueLow)
                || !Double.isFinite(valueHigh)
                || Math.signum(valueLow) == Math.signum(valueHigh)) {
            return null;
        }
        for (int i = 0; i < MAX_BISECTION; i++) {
            double mid = (low + high) / 2;
            double value = npv(amounts, years, mid);
            if (Math.abs(value) <= tolerance || high - low <= RATE_TOLERANCE) {
                return mid;
            }
            if (Math.signum(value) == Math.signum(valueLow)) {
                low = mid;
                valueLow = value;
            } else {
                high = mid;
            }
        }
        return null;
    }

    private static double npv(double[] amounts, double[] years, double rate) {
        double sum = 0;
        for (int i = 0; i < amounts.length; i++) {
            sum += amounts[i] / Math.pow(1 + rate, years[i]);
        }
        return sum;
    }

    private static double derivative(double[] amounts, double[] years, double rate) {
        double sum = 0;
        for (int i = 0; i < amounts.length; i++) {
            sum -= years[i] * amounts[i] / Math.pow(1 + rate, years[i] + 1);
        }
        return sum;
    }
}
