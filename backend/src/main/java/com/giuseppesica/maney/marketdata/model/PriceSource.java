package com.giuseppesica.maney.marketdata.model;

/**
 * Where a daily close came from. The live provider never overwrites a {@code MANUAL} close; a {@code HISTORY} close
 * is only added on a day with no close, and the live provider replaces it.
 */
public enum PriceSource {
    /** The live price provider (today's row and caught-up closes). */
    PROVIDER,
    /** A manual price-history import (removed with docs/shared-instruments.md; existing rows stay). */
    MANUAL,
    /** justETF's daily price history, loaded by ISIN (in EUR). */
    HISTORY
}
