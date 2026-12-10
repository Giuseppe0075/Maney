package com.giuseppesica.maney.marketdata.dto;

import java.math.BigDecimal;
import java.time.Instant;

/** {@code source} is where the price comes from: a venue (XETR, XFRA, XGAT) or a provider name (yahoo). */
public record QuoteResponse(
        BigDecimal price,
        String currency,
        BigDecimal previousClose,
        Instant quotedAt,
        Instant fetchedAt,
        String source) {}
