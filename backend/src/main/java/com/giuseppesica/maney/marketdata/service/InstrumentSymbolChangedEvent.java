package com.giuseppesica.maney.marketdata.service;

/** An instrument was created with a symbol, or got a new one: its quote and price history need loading. */
public record InstrumentSymbolChangedEvent(Long instrumentId) {}
