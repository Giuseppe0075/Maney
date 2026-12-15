package com.giuseppesica.maney.marketdata.dto;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.ProductType;
import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import java.math.BigDecimal;

/**
 * An instrument of the user's list. Everything but {@code taxRate} and {@code taxTreatment} (the user's own settings) is
 * shared and found by the server. {@code productType} is null when unknown; {@code quote} is null until a price has been
 * fetched; {@code exposureSource} is null when the weights are not read from an issuer page. {@code pending} is true
 * while the server has not yet resolved the listing or loaded the price history.
 */
public record InstrumentResponse(
        Long id,
        String isin,
        String name,
        String symbol,
        String exchange,
        String currency,
        AssetClass assetClass,
        ProductType productType,
        BigDecimal taxRate,
        TaxTreatment taxTreatment,
        boolean pending,
        QuoteResponse quote,
        ExposureSourceSummary exposureSource) {}
