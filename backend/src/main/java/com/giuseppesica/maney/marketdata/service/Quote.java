package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A price from a {@link PriceProvider}, already in a real currency (pence converted to pounds). {@code quotedAt} is
 * the market time of the price; {@code previousClose} may be null.
 */
public record Quote(String symbol, BigDecimal price, String currency, BigDecimal previousClose, Instant quotedAt) {}
