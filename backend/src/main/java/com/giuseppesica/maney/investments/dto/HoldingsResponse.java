package com.giuseppesica.maney.investments.dto;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.TaxTreatment;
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
     * {@code costBasis} is the cost of the positions that have a value, so {@code marketValue - costBasis} is
     * {@code unrealizedGain}; {@code unvaluedCostBasis} is the cost of the {@code missingPrices} open positions without a
     * price or FX rate (0 when none). {@code unrealizedGainPct} is relative to {@code costBasis}. {@code realizedGain}
     * covers every position, closed ones included even when they are not listed.
     *
     * <p>{@code estimatedTax} is the tax if every valued position were sold today, by the Italian rules
     * (docs/phase-3-investments.md, "Estimated tax"); {@code offsettableLosses} are the losses that no gain absorbs in
     * that estimate and {@code lossTaxCredit} is them at 26% (an upper bound: usable only against future gains on ETCs
     * and shares). Both are always present and at least 0.
     */
    public record Totals(
            BigDecimal costBasis,
            BigDecimal marketValue,
            BigDecimal unrealizedGain,
            BigDecimal unrealizedGainPct,
            BigDecimal estimatedTax,
            BigDecimal netGain,
            BigDecimal dayChange,
            BigDecimal realizedGain,
            BigDecimal offsettableLosses,
            BigDecimal lossTaxCredit,
            BigDecimal unvaluedCostBasis,
            int missingPrices) {}

    /**
     * {@code quotePrice}/{@code quoteCurrency} are the quote as received; {@code price} is it converted to EUR. Without
     * a quote or an FX rate, {@code price}, {@code marketValue} and what derives from it are null. {@code dayChange} is
     * the value now minus the value at the quote's previous close, the previous close converted at the ECB rate of the
     * trading day before the quote; {@code dayChangePct} is the change of that EUR price per unit (for EUR quotes, the
     * quote's own change). {@code estimatedTax} follows the Italian rules (see {@link Totals}).
     */
    public record Position(
            Long instrumentId,
            String name,
            String isin,
            String symbol,
            AssetClass assetClass,
            TaxTreatment taxTreatment,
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
