package com.giuseppesica.maney.marketdata.service;

/** An instrument as a price provider sees it: its key (symbol or ISIN) and the currency it is quoted in. */
public record PriceTarget(String key, String currency) {}
