package com.giuseppesica.maney.marketdata.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record QuoteResponse(
        BigDecimal price, String currency, BigDecimal previousClose, Instant quotedAt, Instant fetchedAt) {}
