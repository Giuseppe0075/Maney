package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A price from a {@link PriceProvider}, already in a real currency (pence converted to pounds). {@code key} is the
 * symbol or ISIN it was asked for; {@code quotedAt} is the market time of the price. {@code previousClose} may be null
 * (it is then taken from the stored daily prices). {@code source} names the venue, or is null to use the provider's
 * name.
 */
public record Quote(
        String key, BigDecimal price, String currency, BigDecimal previousClose, Instant quotedAt, String source) {

    public Quote(String key, BigDecimal price, String currency, BigDecimal previousClose, Instant quotedAt) {
        this(key, price, currency, previousClose, quotedAt, null);
    }
}
