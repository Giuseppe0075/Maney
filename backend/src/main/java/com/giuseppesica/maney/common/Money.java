package com.giuseppesica.maney.common;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

public final class Money {

    private Money() {}

    public static boolean isKnownCurrency(String code) {
        return code != null
                && Currency.getAvailableCurrencies().stream()
                        .anyMatch(c -> c.getCurrencyCode().equals(code));
    }

    /** Rounds to the currency's minor unit (2 decimals for EUR), as amounts are shown to users. */
    public static BigDecimal display(BigDecimal amount, String currency) {
        int digits = isKnownCurrency(currency) ? Currency.getInstance(currency).getDefaultFractionDigits() : 2;
        return amount.setScale(Math.max(digits, 0), RoundingMode.HALF_EVEN);
    }
}
