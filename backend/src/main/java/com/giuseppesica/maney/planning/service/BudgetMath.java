package com.giuseppesica.maney.planning.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.planning.dto.BudgetProgressResponse.Status;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;

/** The budget rules of docs/phase-6-planning.md, on amounts already in EUR and rounded to cents. */
final class BudgetMath {

    static final BigDecimal WARNING_PCT = new BigDecimal("0.80");
    private static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    private BudgetMath() {}

    /**
     * What rollover carries into the month after {@code spentBefore}: each earlier month's budget (amount plus what
     * it received) minus what it spent, chained from the first month. Negative when overspent.
     */
    static BigDecimal carriedOver(BigDecimal amount, List<BigDecimal> spentBefore) {
        BigDecimal carry = ZERO;
        for (BigDecimal spent : spentBefore) {
            carry = amount.add(carry).subtract(spent);
        }
        return carry;
    }

    /** spent / elapsedDays × daysInMonth, or spent when no day or every day has elapsed. */
    static BigDecimal projected(BigDecimal spent, int elapsedDays, int daysInMonth) {
        if (elapsedDays <= 0 || elapsedDays >= daysInMonth) {
            return money(spent);
        }
        return money(
                spent.multiply(BigDecimal.valueOf(daysInMonth)).divide(BigDecimal.valueOf(elapsedDays), PRECISION));
    }

    /** spent / budget as a fraction with 4 decimals; null when the budget is not positive. */
    static BigDecimal pct(BigDecimal spent, BigDecimal budget) {
        return budget.signum() <= 0 ? null : spent.divide(budget, PRECISION).setScale(4, RoundingMode.HALF_EVEN);
    }

    static Status status(BigDecimal spent, BigDecimal budget, BigDecimal projected) {
        if (spent.compareTo(budget) > 0) {
            return Status.OVER;
        }
        BigDecimal pct = pct(spent, budget);
        if ((pct != null && pct.compareTo(WARNING_PCT) >= 0) || projected.compareTo(budget) > 0) {
            return Status.WARNING;
        }
        return Status.OK;
    }

    static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_EVEN);
    }
}
