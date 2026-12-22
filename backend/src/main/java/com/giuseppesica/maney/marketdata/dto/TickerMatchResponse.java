package com.giuseppesica.maney.marketdata.dto;

/**
 * A security with the ticker the user typed: what to add by its {@code isin}. {@code kind} is {@code STOCK} or
 * {@code FUND}; {@code ticker} is the one that matched, the home market's when both do; {@code inList} says whether it
 * is already in the user's instruments.
 */
public record TickerMatchResponse(String isin, String name, String kind, String ticker, boolean inList) {}
