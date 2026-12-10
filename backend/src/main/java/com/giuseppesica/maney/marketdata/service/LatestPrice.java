package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.time.Instant;

/** The latest quote of an instrument, in the quote's own currency. {@code previousClose} may be null. */
public record LatestPrice(
        Long instrumentId,
        BigDecimal price,
        String currency,
        BigDecimal previousClose,
        Instant quotedAt,
        Instant fetchedAt) {}
