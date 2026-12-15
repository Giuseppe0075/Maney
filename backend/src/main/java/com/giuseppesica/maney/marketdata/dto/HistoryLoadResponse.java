package com.giuseppesica.maney.marketdata.dto;

import java.time.LocalDate;

/**
 * What a price-history load stored: {@code loaded} closes, on days that had none, from {@code from} to {@code to}
 * (both null when nothing new was stored).
 */
public record HistoryLoadResponse(int loaded, LocalDate from, LocalDate to) {}
