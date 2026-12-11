package com.giuseppesica.maney.planning.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Current vs target allocation of the invested part, in EUR (docs/phase-6-planning.md, {@code GET /allocation}).
 * Percentages are percent values with 2 decimals (12.34 = 12.34%), like the targets.
 *
 * <p>{@code level} is {@code ASSET_CLASS} or {@code INSTRUMENT} (the targets' level; {@code ASSET_CLASS} without
 * targets). {@code invested} is the market value of the positions that have a price; {@code missingPrices} counts the
 * open positions left out because they have none. {@code contributionAmount} echoes {@code ?amount=} (null without
 * it, or without targets). {@code refreshing} is true while a background price refresh runs, as in {@code /holdings}.
 */
public record AllocationResponse(
        String currency,
        boolean refreshing,
        String level,
        BigDecimal invested,
        int missingPrices,
        Liquidity liquidity,
        BigDecimal contributionAmount,
        List<Item> items,
        Rebalancing rebalancing) {

    public AllocationResponse withRefreshing(boolean refreshing) {
        return new AllocationResponse(
                currency,
                refreshing,
                level,
                invested,
                missingPrices,
                liquidity,
                contributionAmount,
                items,
                rebalancing);
    }

    /**
     * {@code current}: today's liquidity (all accounts, as in {@code /reports/net-worth}; null without an FX rate);
     * {@code target}: the cash to keep (null if not set); {@code available} = current − target (null if either is).
     */
    public record Liquidity(BigDecimal current, BigDecimal target, BigDecimal available) {}

    /**
     * One asset class or instrument: those with a target and those held. {@code key} is the class or
     * {@code instrument:<id>}; {@code name} is the instrument's name (null for classes).
     *
     * <ul>
     *   <li>{@code currentPct} = value / invested (null when nothing is invested); {@code targetPct} is 0 for what is
     *       held without a target, null when there are no targets at all.
     *   <li>{@code driftPct} = currentPct − targetPct (points); {@code driftAmount} = value − invested × targetPct.
     *   <li>{@code contribution}: this line's share of {@code ?amount=}, never negative; {@code afterPct}: its weight
     *       after the contribution.
     *   <li>{@code rebalanceAmount}: what to buy (+) or sell (−) to reach the target without new money;
     *       {@code rebalanceTax}: the estimated tax on the gains a sell would realize (each instrument's tax rate on
     *       its gain over average cost; losses are not offset).
     * </ul>
     *
     * Without targets, every field after {@code targetPct} is null.
     */
    public record Item(
            String key,
            Long instrumentId,
            String name,
            BigDecimal value,
            BigDecimal currentPct,
            BigDecimal targetPct,
            BigDecimal driftPct,
            BigDecimal driftAmount,
            BigDecimal contribution,
            BigDecimal afterPct,
            BigDecimal rebalanceAmount,
            BigDecimal rebalanceTax) {}

    /** Totals of the rebalancing (informational); null without targets. */
    public record Rebalancing(BigDecimal buys, BigDecimal sells, BigDecimal estimatedTax) {}
}
