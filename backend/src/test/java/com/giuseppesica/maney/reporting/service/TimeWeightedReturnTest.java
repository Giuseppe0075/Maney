package com.giuseppesica.maney.reporting.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.reporting.service.TimeWeightedReturn.SubPeriod;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.junit.jupiter.api.Test;

class TimeWeightedReturnTest {

    private static SubPeriod sub(String start, String inflow, String end, String outflow) {
        return new SubPeriod(
                start == null ? null : new BigDecimal(start),
                new BigDecimal(inflow),
                end == null ? null : new BigDecimal(end),
                new BigDecimal(outflow));
    }

    private static BigDecimal twr(SubPeriod... subPeriods) {
        return TimeWeightedReturn.of(List.of(subPeriods)).orElseThrow().setScale(4, RoundingMode.HALF_EVEN);
    }

    @Test
    void withoutFlowsItIsTheSimpleReturn() {
        assertThat(twr(sub("1000", "0", "1100", "0"))).isEqualByComparingTo("0.1000");
    }

    @Test
    void subPeriodReturnsAreChained() {
        // +10%, then −10%: 1.1 × 0.9 − 1 = −1%, whatever the money added in between.
        assertThat(twr(sub("1000", "0", "1100", "0"), sub("1100", "900", "1800", "0")))
                .isEqualByComparingTo("-0.0100");
    }

    @Test
    void buysAreAddedAtTheStartOfTheirSubPeriod() {
        // 1000 → 2400 after a buy of 1200 at the start: 2400 / (1000 + 1200) − 1.
        assertThat(twr(sub("1000", "1200", "2400", "0"))).isEqualByComparingTo("0.0909");
    }

    @Test
    void sellingEverythingKeepsTheReturnOfTheSoldPosition() {
        // Sold for 1100 what was worth 1000: +10%, not −100%.
        assertThat(twr(sub("1000", "0", "0", "1100"))).isEqualByComparingTo("0.1000");
    }

    @Test
    void sharesBoughtFromNothingStartTheReturn() {
        // Bought 1000 with 10 of fees, worth 1000 at the trade price, then 1100.
        assertThat(twr(sub("0", "1010", "1000", "0"), sub("1000", "0", "1100", "0")))
                .isEqualByComparingTo("0.0891");
    }

    @Test
    void subPeriodsWithNothingInvestedAreSkipped() {
        assertThat(twr(sub("0", "0", "0", "0"), sub("0", "1000", "1050", "0"))).isEqualByComparingTo("0.0500");
    }

    @Test
    void noReturnWhenAValueIsMissing() {
        assertThat(TimeWeightedReturn.of(List.of(sub("1000", "0", null, "0")))).isEmpty();
        assertThat(TimeWeightedReturn.of(List.of(sub(null, "0", "1000", "0")))).isEmpty();
    }

    @Test
    void noReturnWhenNothingWasEverInvested() {
        assertThat(TimeWeightedReturn.of(List.of(sub("0", "0", "0", "0")))).isEmpty();
        assertThat(TimeWeightedReturn.of(List.of())).isEmpty();
    }

    @Test
    void noReturnOnANonPositiveBase() {
        assertThat(TimeWeightedReturn.of(List.of(sub("0", "0", "100", "0")))).isEmpty();
        assertThat(TimeWeightedReturn.of(List.of(sub("-10", "0", "100", "0")))).isEmpty();
    }
}
