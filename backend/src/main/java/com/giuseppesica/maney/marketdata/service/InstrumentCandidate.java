package com.giuseppesica.maney.marketdata.service;

/** A search hit from the price provider: a listing the user can pick a symbol from. */
public record InstrumentCandidate(String symbol, String name, String exchange, String type) {}
