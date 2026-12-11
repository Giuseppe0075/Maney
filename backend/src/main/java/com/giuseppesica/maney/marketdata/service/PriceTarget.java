package com.giuseppesica.maney.marketdata.service;

/**
 * An instrument as a price provider sees it: its key (symbol or ISIN), the currency it is quoted in and its symbol (may
 * be null), which a provider keyed by ISIN can use to find the listing elsewhere (Google Finance).
 */
public record PriceTarget(String key, String currency, String symbol) {

    public PriceTarget(String key, String currency) {
        this(key, currency, null);
    }
}
