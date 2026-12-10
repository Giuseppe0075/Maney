package com.giuseppesica.maney.marketdata.service;

/**
 * An instrument was created, or got a new symbol while the provider prices by symbol: its quote and price history need
 * loading.
 */
public record InstrumentPricesNeededEvent(Long instrumentId) {}
