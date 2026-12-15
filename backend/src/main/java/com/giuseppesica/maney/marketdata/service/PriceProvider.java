package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.PriceSource;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Source of live prices, swappable through {@code maney.market-data.price-provider}. Instruments are identified by the
 * provider's {@link #key() key}: their symbol or their ISIN. Implementations call the network: never call them inside a
 * database transaction.
 */
public interface PriceProvider {

    /** Short name stored as the quote's {@code source} when the quote does not name its venue (≤ 20 characters). */
    String name();

    /** Whether {@link #latest} and {@link #history} take symbols or ISINs. */
    PriceKey key();

    /**
     * Latest quotes by key, for instruments given with their key and their own currency (a provider that sees several
     * currencies for one key prefers that one). A key that fails, or has no recent price, is missing from the map; it
     * never fails the whole call.
     */
    Map<String, Quote> latest(Collection<PriceTarget> targets);

    /**
     * True if the last {@link #latest} call stopped with work left (a catch-up spread over several refreshes): the next
     * refresh is then due after the normal interval even outside market hours.
     */
    default boolean catchingUp() {
        return false;
    }

    /** False if the provider has no price history: the backfill then does nothing (and does not retry). */
    default boolean providesHistory() {
        return true;
    }

    /**
     * How {@link #history} closes are stored: {@code PROVIDER} closes are written like the live ones (replacing an
     * older {@code PROVIDER} close of the day); {@code HISTORY} closes are only added on days with no close at all.
     */
    default PriceSource historySource() {
        return PriceSource.PROVIDER;
    }

    /**
     * Daily closes from {@code from} (inclusive) to today, oldest first.
     *
     * @throws MarketDataUnavailableException if the provider cannot be reached or does not know the key
     */
    List<DailyClose> history(String key, LocalDate from);

    /**
     * Listings matching an ISIN or a name (possibly empty if the provider cannot search).
     *
     * @throws MarketDataUnavailableException if the provider cannot be reached
     */
    List<InstrumentCandidate> search(String query);
}
