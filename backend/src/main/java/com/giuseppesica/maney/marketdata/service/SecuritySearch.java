package com.giuseppesica.maney.marketdata.service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Finds listed securities (shares and funds) by ticker, name or ISIN, to add a share by its ticker and to name the
 * shares justETF does not profile (docs/shared-instruments.md, "Shares and tickers"). Calls the network: never call it
 * inside a database transaction. There is none with {@code maney.market-data.enabled=false}.
 */
public interface SecuritySearch {

    /**
     * The securities matching {@code query}, best first; empty when there are none.
     *
     * @throws MarketDataUnavailableException if the source cannot be reached
     */
    List<Security> search(String query);

    /**
     * The hits whose ticker, home or German, is {@code ticker} (case ignored), one per ISIN: home-ticker matches first,
     * then in the source's order.
     */
    static List<Security> withTicker(String ticker, List<Security> hits) {
        Map<String, Security> byIsin = new LinkedHashMap<>();
        hits.stream()
                .filter(s -> ticker.equalsIgnoreCase(s.ticker()) || ticker.equalsIgnoreCase(s.localTicker()))
                .sorted(Comparator.comparing(s -> !ticker.equalsIgnoreCase(s.ticker())))
                .forEach(s -> byIsin.putIfAbsent(s.isin(), s));
        return List.copyOf(byIsin.values());
    }

    /** The hit with this ISIN, if any. */
    static Optional<Security> withIsin(String isin, List<Security> hits) {
        return hits.stream().filter(s -> s.isin().equals(isin)).findFirst();
    }

    /** What a security is, as far as Maney cares. */
    enum Kind {
        STOCK,
        FUND
    }

    /**
     * One hit: {@code ticker} is the home market's ticker ({@code AAPL}), {@code localTicker} the German one
     * ({@code APC}); either may be null.
     */
    record Security(String isin, String name, Kind kind, String ticker, String localTicker) {}
}
