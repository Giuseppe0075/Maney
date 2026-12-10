package com.giuseppesica.maney.marketdata.service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Source of live prices, swappable through {@code maney.market-data.price-provider}. Implementations call the network:
 * never call them inside a database transaction.
 */
public interface PriceProvider {

    /** Short name stored as the quote's {@code source} (at most 20 characters). */
    String name();

    /**
     * Latest quotes by symbol. A symbol that fails is logged and missing from the map; it never fails the whole call.
     */
    Map<String, Quote> latest(Collection<String> symbols);

    /**
     * Daily closes from {@code from} (inclusive) to today, oldest first.
     *
     * @throws MarketDataUnavailableException if the provider cannot be reached or does not know the symbol
     */
    List<DailyClose> history(String symbol, LocalDate from);

    /**
     * Listings matching an ISIN or a name.
     *
     * @throws MarketDataUnavailableException if the provider cannot be reached
     */
    List<InstrumentCandidate> search(String query);
}
