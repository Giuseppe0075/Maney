package com.giuseppesica.maney.investments.dto;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * The user's positions valued at the latest quotes, in EUR. {@code lastQuoteAt} is the newest quote time among the
 * positions. {@code refreshing} is true while a background price refresh is running. Value-derived totals sum only the
 * positions that have a value and are null when none has one.
 */
public record HoldingsResponse(
        String currency, Instant lastQuoteAt, boolean refreshing, Totals totals, List<Position> positions) {

    public HoldingsResponse withRefreshing(boolean refreshing) {
        return new HoldingsResponse(currency, lastQuoteAt, refreshing, totals, positions);
    }

    /**
     * {@code unrealizedGainPct} is relative to the cost basis of the positions that have a value. {@code realizedGain}
     * covers every position, closed ones included even when they are not listed.
     */
    public record Totals(
            BigDecimal costBasis,
            BigDecimal marketValue,
            BigDecimal unrealizedGain,
            BigDecimal unrealizedGainPct,
            BigDecimal estimatedTax,
            BigDecimal netGain,
            BigDecimal dayChange,
            BigDecimal realizedGain) {}

    /**
     * {@code quotePrice}/{@code quoteCurrency} are the quote as received; {@code price} is it converted to EUR. Without
     * a quote or an FX rate, {@code price}, {@code marketValue} and what derives from it are null.
     */
    public record Position(
            Long instrumentId,
            String name,
            String isin,
            String symbol,
            AssetClass assetClass,
            BigDecimal quantity,
            BigDecimal averageCost,
            BigDecimal costBasis,
            BigDecimal quotePrice,
            String quoteCurrency,
            Instant quotedAt,
            BigDecimal price,
            BigDecimal marketValue,
            BigDecimal unrealizedGain,
            BigDecimal unrealizedGainPct,
            BigDecimal estimatedTax,
            BigDecimal netGain,
            BigDecimal dayChange,
            BigDecimal dayChangePct,
            BigDecimal realizedGain,
            BigDecimal realizedTaxes,
            BigDecimal weightPct) {}
}
