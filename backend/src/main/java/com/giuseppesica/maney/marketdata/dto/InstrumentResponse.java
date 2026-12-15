package com.giuseppesica.maney.marketdata.dto;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import java.math.BigDecimal;

/**
 * {@code quote} is null until a price has been fetched (or when the instrument has no symbol); {@code exposureSource}
 * is null when the instrument's weights are not read from an issuer page.
 */
public record InstrumentResponse(
        Long id,
        String isin,
        String name,
        String symbol,
        String exchange,
        String currency,
        AssetClass assetClass,
        BigDecimal taxRate,
        TaxTreatment taxTreatment,
        QuoteResponse quote,
        ExposureSourceSummary exposureSource) {}
