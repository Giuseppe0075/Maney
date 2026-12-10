package com.giuseppesica.maney.investments.dto;

import java.time.LocalDate;

/** Optional filters for the trade list, bound from query parameters. */
public record TradeFilter(Long instrumentId, Long accountId, LocalDate from, LocalDate to) {}
