package com.giuseppesica.maney.planning.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.investments.service.CapitalGainsTax;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import com.giuseppesica.maney.planning.dto.AllocationResponse.Item;
import com.giuseppesica.maney.planning.dto.AllocationResponse.Rebalancing;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Allocation math on positions already valued in EUR (docs/phase-6-planning.md, "Allocation goals"): weights, drift,
 * the no-sell contribution split and the informational rebalancing. Pure, so it is unit tested on its own.
 */
public final class AllocationCalculator {

    public static final String INSTRUMENT_PREFIX = "instrument:";

    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final MathContext PRECISION = MathContext.DECIMAL128;

    private AllocationCalculator() {}

    public enum Level {
        ASSET_CLASS,
        INSTRUMENT
    }

    /**
     * An open position; {@code marketValue} is null when it has no price. {@code taxRate} is a fraction (0.26),
     * {@code taxTreatment} how Italian tax treats its gains and losses.
     */
    public record Holding(
            Long instrumentId,
            String name,
            AssetClass assetClass,
            BigDecimal marketValue,
            BigDecimal costBasis,
            BigDecimal taxRate,
            TaxTreatment taxTreatment) {}

    /** A target in percent; {@code name} is the instrument's name for instrument keys. */
    public record Target(String key, BigDecimal pct, String name) {}

    /** What the split works on: the line's current value and target percent. */
    public record Slot(String key, BigDecimal value, BigDecimal targetPct) {}

    /** {@code missingPrice}: some position has no price, so contribution and rebalancing were not computed. */
    public record Result(List<Item> items, Rebalancing rebalancing, BigDecimal invested, boolean missingPrice) {}

    /**
     * The allocation at {@code level}; {@code targets} may be empty (current weights only). {@code amount} (≥ 0.01,
     * at most 2 decimals) is the contribution to split, or null.
     *
     * <p>A position without a price makes its line incomplete ({@code missingPrice}, no current weight or drift). Since
     * every position belongs to a line, the split and the rebalancing would then work on a wrong total and advise
     * buying or selling the wrong lines: they are left out (null) for every line.
     */
    public static Result compute(Level level, List<Holding> holdings, List<Target> targets, BigDecimal amount) {
        boolean hasTargets = !targets.isEmpty();
        Map<String, Line> lines = new LinkedHashMap<>();
        for (Target target : targets) {
            lines.put(target.key(), new Line(target.key(), target.name(), target.pct()));
        }
        for (Holding holding : holdings) {
            String key = keyOf(level, holding);
            Line line = lines.computeIfAbsent(
                    key, k -> new Line(k, level == Level.INSTRUMENT ? holding.name() : null, hasTargets ? ZERO : null));
            if (line.name == null && level == Level.INSTRUMENT) {
                line.name = holding.name();
            }
            if (holding.marketValue() == null) {
                line.missingPrice = true;
                continue;
            }
            line.holdings.add(holding);
            line.value = line.value.add(holding.marketValue());
        }
        BigDecimal invested = money(lines.values().stream().map(l -> l.value).reduce(ZERO, BigDecimal::add));
        boolean missingPrice = lines.values().stream().anyMatch(l -> l.missingPrice);
        boolean advise = hasTargets && !missingPrice;

        Map<String, BigDecimal> split = advise && amount != null
                ? split(
                        lines.values().stream()
                                .map(l -> new Slot(l.key, l.value, l.targetPct))
                                .toList(),
                        amount)
                : Map.of();

        Map<String, BigDecimal> sellTaxes = advise ? sellTaxes(lines.values(), invested) : Map.of();
        List<Item> items = new ArrayList<>();
        BigDecimal buys = ZERO;
        BigDecimal sells = ZERO;
        BigDecimal taxes = ZERO;
        for (Line line : lines.values()) {
            BigDecimal value = money(line.value);
            BigDecimal currentPct = invested.signum() == 0 || line.missingPrice ? null : percent(line.value, invested);
            BigDecimal targetPct = line.targetPct == null ? null : line.targetPct.setScale(2, RoundingMode.HALF_EVEN);
            if (!advise) {
                BigDecimal driftPct = currentPct == null || targetPct == null
                        ? null
                        : line.value
                                .multiply(HUNDRED)
                                .divide(invested, PRECISION)
                                .subtract(line.targetPct)
                                .setScale(2, RoundingMode.HALF_EVEN);
                BigDecimal driftAmount = currentPct == null || targetPct == null
                        ? null
                        : money(line.value.subtract(
                                invested.multiply(line.targetPct).divide(HUNDRED, PRECISION)));
                items.add(new Item(
                        line.key,
                        instrumentId(line.key),
                        line.name,
                        line.missingPrice,
                        value,
                        currentPct,
                        targetPct,
                        driftPct,
                        driftAmount,
                        null,
                        null,
                        null,
                        null));
                continue;
            }
            BigDecimal targetValue = invested.multiply(line.targetPct).divide(HUNDRED, PRECISION);
            BigDecimal drift = line.value.subtract(targetValue);
            BigDecimal driftPct = currentPct == null
                    ? null
                    : line.value
                            .multiply(HUNDRED)
                            .divide(invested, PRECISION)
                            .subtract(line.targetPct)
                            .setScale(2, RoundingMode.HALF_EVEN);
            BigDecimal rebalance = money(drift.negate());
            BigDecimal tax = sellTaxes.getOrDefault(line.key, money(ZERO));
            if (rebalance.signum() > 0) {
                buys = buys.add(rebalance);
            } else {
                sells = sells.add(rebalance.negate());
            }
            taxes = taxes.add(tax);
            BigDecimal contribution = amount == null ? null : split.getOrDefault(line.key, money(ZERO));
            BigDecimal afterPct = contribution == null || invested.add(amount).signum() == 0
                    ? null
                    : percent(line.value.add(contribution), invested.add(amount));
            items.add(new Item(
                    line.key,
                    instrumentId(line.key),
                    line.name,
                    false,
                    value,
                    currentPct,
                    targetPct,
                    driftPct,
                    money(drift),
                    contribution,
                    afterPct,
                    rebalance,
                    tax));
        }
        if (hasTargets) {
            items.sort(Comparator.comparing(Item::targetPct, Comparator.reverseOrder())
                    .thenComparing(Item::value, Comparator.reverseOrder())
                    .thenComparing(Item::key));
        } else {
            items.sort(
                    Comparator.comparing(Item::value, Comparator.reverseOrder()).thenComparing(Item::key));
        }
        Rebalancing rebalancing = advise ? new Rebalancing(buys, sells, taxes) : null;
        return new Result(items, rebalancing, invested, missingPrice);
    }

    /**
     * Splits {@code amount} across the slots without selling, filling the most underweight first: the slots with the
     * lowest value/target ratio are raised together to a common level until the money runs out, so the final weights
     * are as close to the targets as buying alone allows. Slots without a target get nothing. Each share is rounded
     * down to the cent and what is left goes to the largest share, so the shares sum exactly to {@code amount} and none
     * is negative (all are 0 when no slot has a target).
     *
     * @param amount positive, at most 2 decimals
     */
    public static Map<String, BigDecimal> split(List<Slot> slots, BigDecimal amount) {
        List<Slot> funded = slots.stream()
                .filter(s -> s.targetPct().signum() > 0)
                .sorted(Comparator.comparing(AllocationCalculator::ratio))
                .toList();
        Map<String, BigDecimal> exact = new LinkedHashMap<>();
        slots.forEach(s -> exact.put(s.key(), ZERO));
        if (funded.isEmpty()) {
            // Nothing has a target: there is nowhere to put the money.
            Map<String, BigDecimal> none = new LinkedHashMap<>();
            slots.forEach(s -> none.put(s.key(), money(ZERO)));
            return none;
        }
        BigDecimal sumValue = ZERO;
        BigDecimal sumTarget = ZERO;
        BigDecimal level = null;
        int filled = 0;
        while (level == null) {
            Slot slot = funded.get(filled);
            sumValue = sumValue.add(slot.value());
            sumTarget = sumTarget.add(slot.targetPct());
            filled++;
            if (filled == funded.size()) {
                level = amount.add(sumValue).divide(sumTarget, PRECISION);
            } else {
                BigDecimal costToNext =
                        ratio(funded.get(filled)).multiply(sumTarget).subtract(sumValue);
                if (costToNext.compareTo(amount) >= 0) {
                    level = amount.add(sumValue).divide(sumTarget, PRECISION);
                }
            }
        }
        for (int i = 0; i < filled; i++) {
            Slot slot = funded.get(i);
            exact.put(
                    slot.key(),
                    level.multiply(slot.targetPct()).subtract(slot.value()).max(ZERO));
        }
        return rounded(exact, amount);
    }

    /** Shares rounded down to cents, with the remainder on the largest one. */
    private static Map<String, BigDecimal> rounded(Map<String, BigDecimal> exact, BigDecimal amount) {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        String largest = null;
        BigDecimal sum = ZERO;
        for (Map.Entry<String, BigDecimal> share : exact.entrySet()) {
            BigDecimal cents = share.getValue().setScale(2, RoundingMode.DOWN);
            result.put(share.getKey(), cents);
            sum = sum.add(cents);
            if (largest == null || share.getValue().compareTo(exact.get(largest)) > 0) {
                largest = share.getKey();
            }
        }
        if (largest != null) {
            result.put(largest, result.get(largest).add(amount.subtract(sum)).setScale(2, RoundingMode.UNNECESSARY));
        }
        return result;
    }

    private static BigDecimal ratio(Slot slot) {
        return slot.value().divide(slot.targetPct(), PRECISION);
    }

    /** The amount to buy (positive) or sell (negative) on a line to reach its target, in cents. */
    private static BigDecimal rebalance(Line line, BigDecimal invested) {
        BigDecimal targetValue = invested.multiply(line.targetPct).divide(HUNDRED, PRECISION);
        return money(targetValue.subtract(line.value));
    }

    /**
     * The tax of the rebalancing per line that sells. Selling {@code sold} EUR of a line is spread over its instruments
     * by value, each realizing its gain (or loss) over average cost in proportion. The gains and losses of all the sales
     * are taxed together by the Italian rules of {@link CapitalGainsTax}, as they would be in the same tax year: a fund's
     * gain alone at its rate, the gains on ETCs and shares after the losses realized by the other sales.
     */
    private static Map<String, BigDecimal> sellTaxes(Iterable<Line> lines, BigDecimal invested) {
        List<String> keys = new ArrayList<>();
        List<CapitalGainsTax.Gain> gains = new ArrayList<>();
        for (Line line : lines) {
            BigDecimal sold = rebalance(line, invested).negate();
            if (sold.signum() <= 0 || line.value.signum() <= 0) {
                continue;
            }
            for (Holding holding : line.holdings) {
                BigDecimal gain = sold.multiply(holding.marketValue().subtract(holding.costBasis()))
                        .divide(line.value, PRECISION);
                keys.add(line.key);
                gains.add(new CapitalGainsTax.Gain(gain, holding.taxRate(), holding.taxTreatment()));
            }
        }
        List<BigDecimal> taxes = CapitalGainsTax.estimate(gains).taxes();
        Map<String, BigDecimal> byLine = new LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            byLine.merge(keys.get(i), taxes.get(i), BigDecimal::add);
        }
        return byLine;
    }

    public static String keyOf(Level level, Holding holding) {
        return level == Level.INSTRUMENT
                ? INSTRUMENT_PREFIX + holding.instrumentId()
                : holding.assetClass().name();
    }

    private static Long instrumentId(String key) {
        return key.startsWith(INSTRUMENT_PREFIX) ? Long.valueOf(key.substring(INSTRUMENT_PREFIX.length())) : null;
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        return part.multiply(HUNDRED).divide(whole, PRECISION).setScale(2, RoundingMode.HALF_EVEN);
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_EVEN);
    }

    private static final class Line {
        final String key;
        String name;
        final BigDecimal targetPct;
        final List<Holding> holdings = new ArrayList<>();
        BigDecimal value = ZERO;
        boolean missingPrice;

        Line(String key, String name, BigDecimal targetPct) {
            this.key = key;
            this.name = name;
            this.targetPct = targetPct;
        }
    }
}
