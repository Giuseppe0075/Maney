package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;

/**
 * ECB rates of some currencies loaded once for a date range, so a report can convert many amounts without a query
 * each. Same rule as {@link PriceService#toEur}: the rate of the date, or of the last day before it that has one.
 * Dates before the loaded range have no rate.
 */
public final class EurRates {

    private static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    /** Units of the currency per 1 EUR, by currency and date. */
    private final Map<String, NavigableMap<LocalDate, BigDecimal>> rates;

    EurRates(Map<String, NavigableMap<LocalDate, BigDecimal>> rates) {
        this.rates = rates;
    }

    /** {@code amount} in EUR, not rounded; empty when the currency has no rate on or before {@code date}. */
    public Optional<BigDecimal> toEur(BigDecimal amount, String currency, LocalDate date) {
        if (PriceService.BASE_CURRENCY.equals(currency)) {
            return Optional.of(amount);
        }
        NavigableMap<LocalDate, BigDecimal> byDate = rates.get(currency);
        Map.Entry<LocalDate, BigDecimal> rate = byDate == null ? null : byDate.floorEntry(date);
        return rate == null ? Optional.empty() : Optional.of(amount.divide(rate.getValue(), PRECISION));
    }
}
