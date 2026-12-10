package com.giuseppesica.maney.marketdata.service;

/**
 * A search hit from the price provider. Every field may be null: {@code symbol} is null for providers keyed by ISIN;
 * {@code currency} is the currency the listing trades in, when the provider knows it.
 */
public record InstrumentCandidate(String symbol, String name, String exchange, String type, String currency) {}
