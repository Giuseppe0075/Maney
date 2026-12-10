package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * A price from a {@link PriceProvider}, already in a real currency (pence converted to pounds). {@code key} is the
 * symbol or ISIN it was asked for; {@code quotedAt} is the market time of the price. {@code previousClose} may be null
 * (it is then taken from the stored daily prices in the same currency). {@code source} names the venue, or is null to
 * use the provider's name. {@code earlierCloses} are the closes of earlier market days the provider saw while catching
 * up after a gap (the last trade of each day), oldest first; they are stored before the quote, so the previous close
 * comes from them.
 */
public record Quote(
        String key,
        BigDecimal price,
        String currency,
        BigDecimal previousClose,
        Instant quotedAt,
        String source,
        List<DailyClose> earlierCloses) {

    public Quote {
        earlierCloses = earlierCloses == null ? List.of() : List.copyOf(earlierCloses);
    }

    public Quote(
            String key, BigDecimal price, String currency, BigDecimal previousClose, Instant quotedAt, String source) {
        this(key, price, currency, previousClose, quotedAt, source, List.of());
    }

    public Quote(String key, BigDecimal price, String currency, BigDecimal previousClose, Instant quotedAt) {
        this(key, price, currency, previousClose, quotedAt, null, List.of());
    }
}
