package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.ProductType;

/**
 * What the server found about an ISIN. {@code name}, {@code productType} and {@code assetClass} are null when the
 * source does not say: an existing instrument keeps what it has, a new one falls back to its ISIN, {@code OTHER}
 * (see {@link InstrumentCatalog#create}). {@code listingKnown} tells a found listing (or a definite "none": then
 * {@code symbol} and {@code exchange} are null and prices come by ISIN from Deutsche Börse, in EUR) apart from a source
 * that says nothing about the listing; {@code currency} is non-null when the listing is known.
 */
public record ResolvedInstrument(
        String name,
        ProductType productType,
        AssetClass assetClass,
        String symbol,
        String exchange,
        String currency,
        boolean listingKnown) {}
