package com.giuseppesica.maney.reporting.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * How report numbers are shown (docs/phase-4-reporting.md): money with 2 decimals, percentages as fractions with 4
 * decimals (0.1234 = 12.34%), both HALF_EVEN; quantities as stored without trailing zeros. Null stays null.
 */
final class ReportRounding {

    static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    private ReportRounding() {}

    static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_EVEN);
    }

    static BigDecimal fraction(BigDecimal value) {
        return value == null ? null : value.setScale(4, RoundingMode.HALF_EVEN);
    }

    /** {@code part / whole} as a fraction with 4 decimals; null if either is null or {@code whole} is zero. */
    static BigDecimal ratio(BigDecimal part, BigDecimal whole) {
        if (part == null || whole == null || whole.signum() == 0) {
            return null;
        }
        return fraction(part.divide(whole, PRECISION));
    }

    static BigDecimal quantity(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
