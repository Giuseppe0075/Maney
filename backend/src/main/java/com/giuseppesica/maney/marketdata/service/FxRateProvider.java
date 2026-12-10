package com.giuseppesica.maney.marketdata.service;

import java.time.LocalDate;
import java.util.List;

/** Source of EUR reference rates. Implementations call the network: never call them inside a database transaction. */
public interface FxRateProvider {

    /**
     * All rates published on or after {@code from}.
     *
     * @throws MarketDataUnavailableException if the source cannot be reached or its answer cannot be read
     */
    List<ReferenceRate> rates(LocalDate from);
}
