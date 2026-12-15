package com.giuseppesica.maney.marketdata.service;

import java.util.Optional;

/**
 * Finds what an instrument is from its ISIN alone: name, product type, asset class and the listing to price from
 * (docs/shared-instruments.md, "Resolution"). Calls the network: never call it inside a database transaction. There is
 * none with {@code maney.market-data.enabled=false}.
 */
public interface IsinResolver {

    /**
     * Empty when no source knows the ISIN.
     *
     * @throws MarketDataUnavailableException if the sources cannot be reached
     */
    Optional<ResolvedInstrument> resolve(String isin);
}
