package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.Instrument;

/** What a {@link PriceProvider} identifies instruments by. */
public enum PriceKey {
    /** The provider-specific {@code symbol} (e.g. Yahoo's IWDA.AS); instruments without one get no price. */
    SYMBOL,
    /** The ISIN, which every instrument has; {@code symbol} is then informational only. */
    ISIN;

    /** The instrument's key for this kind of provider; null if it has none. */
    public String of(Instrument instrument) {
        return this == SYMBOL ? instrument.getSymbol() : instrument.getIsin();
    }
}
