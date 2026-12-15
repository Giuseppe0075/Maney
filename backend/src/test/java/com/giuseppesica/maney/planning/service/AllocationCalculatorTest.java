package com.giuseppesica.maney.planning.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import com.giuseppesica.maney.planning.dto.AllocationResponse.Item;
import com.giuseppesica.maney.planning.service.AllocationCalculator.Holding;
import com.giuseppesica.maney.planning.service.AllocationCalculator.Level;
import com.giuseppesica.maney.planning.service.AllocationCalculator.Result;
import com.giuseppesica.maney.planning.service.AllocationCalculator.Slot;
import com.giuseppesica.maney.planning.service.AllocationCalculator.Target;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class AllocationCalculatorTest {

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    private static Slot slot(String key, String value, String targetPct) {
        return new Slot(key, bd(value), bd(targetPct));
    }

    private static BigDecimal sum(Map<String, BigDecimal> split) {
        return split.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void splitReachesTheTargetsWhenTheAmountIsEnough() {
        // 700/200/100 + 500 = 1500: the targets are 900/450/150, exactly reachable without selling.
        Map<String, BigDecimal> split = AllocationCalculator.split(
                List.of(slot("A", "700", "60"), slot("B", "200", "30"), slot("C", "100", "10")), bd("500"));
        assertThat(split)
                .containsExactly(
                        Map.entry("A", bd("200.00")), Map.entry("B", bd("250.00")), Map.entry("C", bd("50.00")));
    }

    @Test
    void splitFillsTheMostUnderweightFirst() {
        // B is far below target: all the money goes to it, nothing to the overweight A.
        Map<String, BigDecimal> split =
                AllocationCalculator.split(List.of(slot("A", "900", "50"), slot("B", "100", "50")), bd("300"));
        assertThat(split).containsExactly(Map.entry("A", bd("0.00")), Map.entry("B", bd("300.00")));
    }

    @Test
    void splitRaisesTheUnderweightTogetherOnceTheyMeet() {
        // Ratios value/target: A 2, B 4, C 20. Bringing A to B's ratio costs 50; the other 150 is shared by A and B
        // in proportion to their targets (25:25), so A gets 50 + 75 and B 75. C, overweight, gets nothing.
        Map<String, BigDecimal> split = AllocationCalculator.split(
                List.of(slot("A", "50", "25"), slot("B", "100", "25"), slot("C", "1000", "50")), bd("200"));
        assertThat(split)
                .containsExactly(Map.entry("A", bd("125.00")), Map.entry("B", bd("75.00")), Map.entry("C", bd("0.00")));
    }

    @Test
    void splitRoundsToCentsAndPutsTheRemainderOnTheLargestShare() {
        Map<String, BigDecimal> split = AllocationCalculator.split(
                List.of(slot("A", "0", "33.3333"), slot("B", "0", "33.3333"), slot("C", "0", "33.3334")), bd("100"));
        assertThat(split)
                .containsExactly(Map.entry("A", bd("33.33")), Map.entry("B", bd("33.33")), Map.entry("C", bd("33.34")));
        assertThat(sum(split)).isEqualByComparingTo("100");
    }

    @Test
    void splitGivesNothingToLinesWithoutTarget() {
        Map<String, BigDecimal> split =
                AllocationCalculator.split(List.of(slot("A", "0", "0"), slot("B", "500", "100")), bd("10.01"));
        assertThat(split).containsExactly(Map.entry("A", bd("0.00")), Map.entry("B", bd("10.01")));
    }

    @Test
    void splitAlwaysSumsToTheAmountAndIsNeverNegative() {
        Random random = new Random(42);
        for (int run = 0; run < 500; run++) {
            int n = 1 + random.nextInt(6);
            int[] weights = new int[n];
            int total = 0;
            for (int i = 0; i < n; i++) {
                weights[i] = 1 + random.nextInt(100);
                total += weights[i];
            }
            List<Slot> slots = new java.util.ArrayList<>();
            BigDecimal assigned = BigDecimal.ZERO;
            for (int i = 0; i < n; i++) {
                BigDecimal pct = i == n - 1
                        ? bd("100").subtract(assigned)
                        : BigDecimal.valueOf(weights[i] * 100.0 / total).setScale(4, java.math.RoundingMode.DOWN);
                assigned = assigned.add(pct);
                slots.add(new Slot("k" + i, BigDecimal.valueOf(random.nextInt(100_000), 2), pct));
            }
            BigDecimal amount = BigDecimal.valueOf(1 + random.nextInt(1_000_000), 2);
            Map<String, BigDecimal> split = AllocationCalculator.split(slots, amount);
            assertThat(sum(split)).as("run %d", run).isEqualByComparingTo(amount);
            assertThat(split.values()).allSatisfy(share -> {
                assertThat(share.signum()).isGreaterThanOrEqualTo(0);
                assertThat(share.scale()).isEqualTo(2);
            });
        }
    }

    // Two equity ETFs (600 and 200) and a bond (200): 80% equity, 20% bonds.
    private static final List<Holding> HOLDINGS = List.of(
            new Holding(1L, "World", AssetClass.EQUITY, bd("600.00"), bd("400.00"), bd("0.26"), TaxTreatment.FUND),
            new Holding(2L, "Emerging", AssetClass.EQUITY, bd("200.00"), bd("250.00"), bd("0.26"), TaxTreatment.FUND),
            new Holding(3L, "BTP", AssetClass.BOND, bd("200.00"), bd("150.00"), bd("0.125"), TaxTreatment.FUND));

    private static Item item(Result result, String key) {
        return result.items().stream()
                .filter(i -> i.key().equals(key))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void classLevelGroupsInstrumentsByAssetClass() {
        Result result = AllocationCalculator.compute(
                Level.ASSET_CLASS,
                HOLDINGS,
                List.of(new Target("EQUITY", bd("60"), null), new Target("BOND", bd("40"), null)),
                bd("100.00"));

        assertThat(result.invested()).isEqualByComparingTo("1000.00");
        Item equity = item(result, "EQUITY");
        assertThat(equity.value()).isEqualByComparingTo("800.00");
        assertThat(equity.currentPct()).isEqualByComparingTo("80.00");
        assertThat(equity.driftPct()).isEqualByComparingTo("20.00");
        assertThat(equity.driftAmount()).isEqualByComparingTo("200.00");
        // 1100 total → bonds' target is 440, 240 away: all 100 goes to bonds.
        assertThat(equity.contribution()).isEqualByComparingTo("0.00");
        assertThat(item(result, "BOND").contribution()).isEqualByComparingTo("100.00");
        assertThat(item(result, "BOND").afterPct()).isEqualByComparingTo("27.27");
        // Selling 200 of equity: World realizes 200 × 200/800 = 50 (tax 13.00); Emerging is at a loss (no tax).
        assertThat(equity.rebalanceAmount()).isEqualByComparingTo("-200.00");
        assertThat(equity.rebalanceTax()).isEqualByComparingTo("13.00");
        assertThat(item(result, "BOND").rebalanceAmount()).isEqualByComparingTo("200.00");
        assertThat(item(result, "BOND").rebalanceTax()).isEqualByComparingTo("0.00");
        assertThat(result.rebalancing().buys()).isEqualByComparingTo("200.00");
        assertThat(result.rebalancing().sells()).isEqualByComparingTo("200.00");
        assertThat(result.rebalancing().estimatedTax()).isEqualByComparingTo("13.00");
    }

    @Test
    void instrumentLevelSplitsAcrossInstruments() {
        Result result = AllocationCalculator.compute(
                Level.INSTRUMENT,
                HOLDINGS,
                List.of(
                        new Target("instrument:1", bd("50"), "World"),
                        new Target("instrument:2", bd("30"), "Emerging"),
                        new Target("instrument:3", bd("20"), "BTP")),
                bd("100.00"));

        // Ratios value/target: Emerging 6.67, BTP 10, World 12. Bringing Emerging to 10 costs exactly 100.
        assertThat(item(result, "instrument:2").contribution()).isEqualByComparingTo("100.00");
        assertThat(item(result, "instrument:3").contribution()).isEqualByComparingTo("0.00");
        assertThat(item(result, "instrument:1").contribution()).isEqualByComparingTo("0.00");
        assertThat(item(result, "instrument:1").instrumentId()).isEqualTo(1L);
        assertThat(item(result, "instrument:1").name()).isEqualTo("World");
        assertThat(item(result, "instrument:1").currentPct()).isEqualByComparingTo("60.00");
        // Selling 100 of BTP? No: BTP is on target (20%); World sells 100 and realizes 100 × 200/600 at 26%.
        assertThat(item(result, "instrument:3").rebalanceAmount()).isEqualByComparingTo("0.00");
        assertThat(item(result, "instrument:1").rebalanceAmount()).isEqualByComparingTo("-100.00");
        assertThat(item(result, "instrument:1").rebalanceTax()).isEqualByComparingTo("8.67");
    }

    @Test
    void heldWithoutTargetIsOverweightAndTargetWithoutHoldingIsListed() {
        Result result = AllocationCalculator.compute(
                Level.INSTRUMENT,
                HOLDINGS,
                List.of(new Target("instrument:1", bd("50"), "World"), new Target("instrument:9", bd("50"), "New")),
                bd("50.00"));

        assertThat(item(result, "instrument:9").value()).isEqualByComparingTo("0.00");
        assertThat(item(result, "instrument:9").name()).isEqualTo("New");
        assertThat(item(result, "instrument:9").contribution()).isEqualByComparingTo("50.00");
        Item btp = item(result, "instrument:3");
        assertThat(btp.targetPct()).isEqualByComparingTo("0");
        assertThat(btp.contribution()).isEqualByComparingTo("0.00");
        // Selling all of BTP realizes 50 at 12.5%.
        assertThat(btp.rebalanceAmount()).isEqualByComparingTo("-200.00");
        assertThat(btp.rebalanceTax()).isEqualByComparingTo("6.25");
    }

    @Test
    void rebalancingOffsetsAnEtcGainWithTheLossesOfTheOtherSales() {
        // Gold ETC (OTHER) 1000 bought at 600, an equity ETF 500 bought at 600, a bond ETF 500 at cost: all on 0%
        // except the bond at 100%, so gold and equity are sold entirely.
        List<Holding> holdings = List.of(
                new Holding(
                        1L, "Gold", AssetClass.COMMODITY, bd("1000.00"), bd("600.00"), bd("0.26"), TaxTreatment.OTHER),
                new Holding(2L, "World", AssetClass.EQUITY, bd("500.00"), bd("600.00"), bd("0.26"), TaxTreatment.FUND),
                new Holding(3L, "Bond", AssetClass.BOND, bd("500.00"), bd("500.00"), bd("0.125"), TaxTreatment.FUND));
        Result result = AllocationCalculator.compute(
                Level.ASSET_CLASS, holdings, List.of(new Target("BOND", bd("100"), null)), null);

        // Gold realizes 400, the ETF a loss of 100 that offsets it: (400 − 100) × 26% = 78.00 instead of 104.00.
        assertThat(item(result, "COMMODITY").rebalanceAmount()).isEqualByComparingTo("-1000.00");
        assertThat(item(result, "COMMODITY").rebalanceTax()).isEqualByComparingTo("78.00");
        assertThat(item(result, "EQUITY").rebalanceTax()).isEqualByComparingTo("0.00");
        assertThat(result.rebalancing().estimatedTax()).isEqualByComparingTo("78.00");
    }

    @Test
    void rebalancingNeverOffsetsAFundGain() {
        // The same, with the gold held through a fund: its gain is taxed alone, the ETF loss does not reduce it.
        List<Holding> holdings = List.of(
                new Holding(
                        1L, "Gold", AssetClass.COMMODITY, bd("1000.00"), bd("600.00"), bd("0.26"), TaxTreatment.FUND),
                new Holding(2L, "World", AssetClass.EQUITY, bd("500.00"), bd("600.00"), bd("0.26"), TaxTreatment.FUND),
                new Holding(3L, "Bond", AssetClass.BOND, bd("500.00"), bd("500.00"), bd("0.125"), TaxTreatment.FUND));
        Result result = AllocationCalculator.compute(
                Level.ASSET_CLASS, holdings, List.of(new Target("BOND", bd("100"), null)), null);

        assertThat(item(result, "COMMODITY").rebalanceTax()).isEqualByComparingTo("104.00");
        assertThat(result.rebalancing().estimatedTax()).isEqualByComparingTo("104.00");
    }

    @Test
    void positionWithoutPriceBlocksContributionAndRebalancing() {
        // Equity 10,000 priced and gold 10,000 unpriced, targets 50/50: treating gold as 0 would put the whole
        // contribution in gold and sell 5,000 of equity.
        List<Holding> holdings = List.of(
                new Holding(
                        1L, "World", AssetClass.EQUITY, bd("10000.00"), bd("8000.00"), bd("0.26"), TaxTreatment.FUND),
                new Holding(2L, "Gold", AssetClass.OTHER, null, bd("9000.00"), bd("0.26"), TaxTreatment.OTHER));
        Result result = AllocationCalculator.compute(
                Level.ASSET_CLASS,
                holdings,
                List.of(new Target("EQUITY", bd("50"), null), new Target("OTHER", bd("50"), null)),
                bd("500.00"));

        assertThat(result.missingPrice()).isTrue();
        assertThat(result.rebalancing()).isNull();
        assertThat(result.items()).allSatisfy(i -> {
            assertThat(i.contribution()).isNull();
            assertThat(i.afterPct()).isNull();
            assertThat(i.rebalanceAmount()).isNull();
            assertThat(i.rebalanceTax()).isNull();
        });
        Item equity = item(result, "EQUITY");
        assertThat(equity.missingPrice()).isFalse();
        assertThat(equity.currentPct()).isEqualByComparingTo("100.00");
        assertThat(equity.driftPct()).isEqualByComparingTo("50.00");
        assertThat(equity.driftAmount()).isEqualByComparingTo("5000.00");
        Item gold = item(result, "OTHER");
        assertThat(gold.missingPrice()).isTrue();
        assertThat(gold.value()).isEqualByComparingTo("0.00");
        assertThat(gold.currentPct()).isNull();
        assertThat(gold.driftPct()).isNull();
        assertThat(gold.driftAmount()).isNull();

        // An unpriced position held without a target blocks the advice too (its line exists at the targets' level).
        Result untargeted = AllocationCalculator.compute(
                Level.ASSET_CLASS, holdings, List.of(new Target("EQUITY", bd("100"), null)), bd("500.00"));
        assertThat(untargeted.rebalancing()).isNull();
        assertThat(item(untargeted, "EQUITY").contribution()).isNull();
        assertThat(item(untargeted, "OTHER").targetPct()).isEqualByComparingTo("0");
    }

    @Test
    void withoutTargetsOnlyCurrentWeights() {
        Result result = AllocationCalculator.compute(Level.ASSET_CLASS, HOLDINGS, List.of(), null);
        assertThat(result.rebalancing()).isNull();
        assertThat(result.items()).extracting(Item::key).containsExactly("EQUITY", "BOND");
        assertThat(item(result, "EQUITY").targetPct()).isNull();
        assertThat(item(result, "EQUITY").contribution()).isNull();
    }
}
