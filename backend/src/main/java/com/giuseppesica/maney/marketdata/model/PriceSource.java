package com.giuseppesica.maney.marketdata.model;

/**
 * Where a daily close came from. The live provider never overwrites a {@code MANUAL} or {@code SHEET} close; a
 * {@code HISTORY} close is only added on a day with no close, and both the live provider and imports replace it.
 */
public enum PriceSource {
    /** The live price provider (today's row and caught-up closes). */
    PROVIDER,
    /** A manual price-history import. */
    MANUAL,
    /** Derived from the sheet's "Storico Patrimonio" tab (month-end value / quantity held). */
    SHEET,
    /** justETF's daily price history, loaded by ISIN (in EUR). */
    HISTORY
}
