package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;

/**
 * Daily closes of some instruments loaded once for a date range, valued in EUR (docs/phase-4-reporting.md, "Valuation
 * rules"): the price at the end of a past day is the newest close on or before it, at most {@value #MAX_AGE_DAYS} days
 * old, converted at the ECB rate on or before that close's date.
 */
public final class DailyCloses {

    public static final int MAX_AGE_DAYS = 31;

    private final Map<Long, NavigableMap<LocalDate, InstrumentPriceDaily>> closes;
    private final EurRates rates;

    DailyCloses(Map<Long, NavigableMap<LocalDate, InstrumentPriceDaily>> closes, EurRates rates) {
        this.closes = closes;
        this.rates = rates;
    }

    /**
     * EUR per unit at the end of {@code date}, not rounded; empty when there is no close in the
     * {@value #MAX_AGE_DAYS} days up to it or no FX rate for it.
     */
    public Optional<BigDecimal> eurPrice(Long instrumentId, LocalDate date) {
        NavigableMap<LocalDate, InstrumentPriceDaily> byDate = closes.get(instrumentId);
        Map.Entry<LocalDate, InstrumentPriceDaily> close = byDate == null ? null : byDate.floorEntry(date);
        if (close == null || close.getKey().isBefore(date.minusDays(MAX_AGE_DAYS))) {
            return Optional.empty();
        }
        InstrumentPriceDaily row = close.getValue();
        return rates.toEur(row.getClose(), row.getCurrency(), row.getPriceDate());
    }
}
