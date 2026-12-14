package com.giuseppesica.maney.planning.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Current vs target allocation of the invested part, in EUR (docs/phase-6-planning.md, {@code GET /allocation}).
 * Percentages are percent values with 2 decimals (12.34 = 12.34%), like the targets.
 *
 * <p>{@code level} is {@code ASSET_CLASS} or {@code INSTRUMENT} (the targets' level; {@code ASSET_CLASS} without
 * targets). {@code invested} is the market value of the positions that have a price; {@code missingPrices} counts the
 * open positions without one (see {@link Item#missingPrice()}). {@code contributionAmount} echoes {@code ?amount=}
 * (null without it, without targets, or with a missing price). {@code refreshing} is true while a background price refresh runs, as in {@code /holdings}.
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
     *
     * <p>{@code missingPrice}: the line holds a position without a price. Its {@code value} counts only the priced
     * positions and its {@code currentPct}, {@code driftPct} and {@code driftAmount} are null. While any line has one,
     * the totals are incomplete, so {@code contribution}, {@code afterPct}, {@code rebalanceAmount} and
     * {@code rebalanceTax} are null on every line (and {@code rebalancing} and {@code contributionAmount} too); the
     * priced lines keep their current weight, target and drift.
     */
    public record Item(
            String key,
            Long instrumentId,
            String name,
            boolean missingPrice,
            BigDecimal value,
            BigDecimal currentPct,
            BigDecimal targetPct,
            BigDecimal driftPct,
            BigDecimal driftAmount,
            BigDecimal contribution,
            BigDecimal afterPct,
            BigDecimal rebalanceAmount,
            BigDecimal rebalanceTax) {}

    /** Totals of the rebalancing (informational); null without targets or with a missing price. */
    public record Rebalancing(BigDecimal buys, BigDecimal sells, BigDecimal estimatedTax) {}
}
