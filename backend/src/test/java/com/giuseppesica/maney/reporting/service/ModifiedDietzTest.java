package com.giuseppesica.maney.reporting.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ModifiedDietzTest {

    private static final LocalDate FROM = LocalDate.of(2026, 1, 1);
    private static final LocalDate TO = FROM.plusDays(100);

    private static BigDecimal rounded(Optional<BigDecimal> rate) {
        return rate.orElseThrow().setScale(4, RoundingMode.HALF_EVEN);
    }

    private static DatedAmount flow(int day, String amount) {
        return new DatedAmount(FROM.plusDays(day), new BigDecimal(amount));
    }

    @Test
    void withoutFlowsItIsTheSimpleReturn() {
        assertThat(rounded(ModifiedDietz.rate(FROM, TO, new BigDecimal("1000"), new BigDecimal("1050"), List.of())))
                .isEqualByComparingTo("0.0500");
    }

    @Test
    void flowsWeighByTheShareOfThePeriodLeft() {
        // gain = 2300 − 1000 − 1000 = 300; a buy of 1000 after 25 of 100 days weighs 0.75: 300 / 1750.
        assertThat(rounded(ModifiedDietz.rate(
                        FROM, TO, new BigDecimal("1000"), new BigDecimal("2300"), List.of(flow(25, "1000")))))
                .isEqualByComparingTo("0.1714");
    }

    @Test
    void aSellLowersTheBase() {
        // gain = 600 − 1000 + 500 = 100; a sell of 500 after 60 days weighs 0.4: 100 / (1000 − 200).
        assertThat(rounded(ModifiedDietz.rate(
                        FROM, TO, new BigDecimal("1000"), new BigDecimal("600"), List.of(flow(60, "-500")))))
                .isEqualByComparingTo("0.1250");
    }

    @Test
    void aFlowOnTheLastDayWeighsNothing() {
        // Bought from nothing on the last day for 1000 with fees, worth 990: the denominator is 0.
        assertThat(ModifiedDietz.rate(FROM, TO, BigDecimal.ZERO, new BigDecimal("990"), List.of(flow(100, "1000"))))
                .isEmpty();
    }

    @Test
    void noRateWithoutABaseOrDaysOrEndValue() {
        assertThat(ModifiedDietz.rate(FROM, TO, BigDecimal.ZERO, BigDecimal.ZERO, List.of()))
                .isEmpty();
        assertThat(ModifiedDietz.rate(FROM, FROM, new BigDecimal("1000"), new BigDecimal("1100"), List.of()))
                .isEmpty();
        assertThat(ModifiedDietz.rate(FROM, TO, new BigDecimal("1000"), null, List.of()))
                .isEmpty();
    }
}
