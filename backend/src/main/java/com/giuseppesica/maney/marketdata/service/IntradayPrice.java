package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.time.Instant;

/** A quote stored during a day, in the quote's own currency; {@code quotedAt} is its market time. */
public record IntradayPrice(Long instrumentId, Instant quotedAt, BigDecimal price, String currency) {}
