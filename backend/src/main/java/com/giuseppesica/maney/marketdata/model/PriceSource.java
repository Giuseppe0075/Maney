package com.giuseppesica.maney.marketdata.model;

/** Where a daily close came from. The live provider never overwrites a {@code MANUAL} or {@code SHEET} close. */
public enum PriceSource {
    /** The live price provider (today's row and caught-up closes). */
    PROVIDER,
    /** A manual price-history import. */
    MANUAL,
    /** Derived from the sheet's "Storico Patrimonio" tab (month-end value / quantity held). */
    SHEET
}
