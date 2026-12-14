package com.giuseppesica.maney.investments.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * How investment numbers are shown (docs/phase-3-investments.md, "API"): money with 2 decimals, prices with 4 (6 under
 * 1), quantities as stored without trailing zeros, percentages as percent values with 2 decimals. Null stays null.
 */
final class Rounding {

    static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    private Rounding() {}

    static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_EVEN);
    }

    /** A trade's own amount as entered: at least 2 decimals, up to the 4 it may have. */
    static BigDecimal tradeAmount(BigDecimal value) {
        if (value == null) {
            return null;
        }
        int scale = Math.min(4, Math.max(2, value.stripTrailingZeros().scale()));
        return value.setScale(scale, RoundingMode.HALF_EVEN);
    }

    static BigDecimal price(BigDecimal value) {
        if (value == null) {
            return null;
        }
        int scale = value.abs().compareTo(BigDecimal.ONE) < 0 ? 6 : 4;
        return value.setScale(scale, RoundingMode.HALF_EVEN);
    }

    static BigDecimal quantity(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    /** {@code part / whole} as a percent value; null if either is null or {@code whole} is zero. */
    static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        if (part == null || whole == null || whole.signum() == 0) {
            return null;
        }
        return part.divide(whole, PRECISION).movePointRight(2).setScale(2, RoundingMode.HALF_EVEN);
    }
}
