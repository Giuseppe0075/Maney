package com.giuseppesica.maney.reporting.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class XirrTest {

    private static final LocalDate DAY0 = LocalDate.of(2025, 1, 1);

    private static DatedAmount flow(int day, String amount) {
        return new DatedAmount(DAY0.plusDays(day), new BigDecimal(amount));
    }

    private static BigDecimal rounded(Optional<BigDecimal> rate) {
        assertThat(rate).isPresent();
        return rate.get().setScale(4, RoundingMode.HALF_EVEN);
    }

    @Test
    void tenPercentOverOneYear() {
        assertThat(rounded(Xirr.rate(List.of(flow(0, "-1000"), flow(365, "1100")))))
                .isEqualByComparingTo("0.1000");
    }

    @Test
    void halfAYearAnnualizes() {
        // 1000 → 1050 in 182.5 days would be (1.05)^2 − 1; over 182 days the exponent is 365/182.
        double expected = Math.pow(1.05, 365.0 / 182) - 1;
        assertThat(rounded(Xirr.rate(List.of(flow(0, "-1000"), flow(182, "1050")))))
                .isEqualByComparingTo(BigDecimal.valueOf(expected).setScale(4, RoundingMode.HALF_EVEN));
    }

    @Test
    void severalFlowsMatchTheSpreadsheetFunction() {
        // The classic XIRR example: Excel and LibreOffice give 0.373362535.
        List<DatedAmount> flows = List.of(
                new DatedAmount(LocalDate.of(2008, 1, 1), new BigDecimal("-10000")),
                new DatedAmount(LocalDate.of(2008, 3, 1), new BigDecimal("2750")),
                new DatedAmount(LocalDate.of(2008, 10, 30), new BigDecimal("4250")),
                new DatedAmount(LocalDate.of(2009, 2, 15), new BigDecimal("3250")),
                new DatedAmount(LocalDate.of(2009, 4, 1), new BigDecimal("2750")));
        assertThat(rounded(Xirr.rate(flows))).isEqualByComparingTo("0.3734");
    }

    @Test
    void aLossIsNegative() {
        assertThat(rounded(Xirr.rate(List.of(flow(0, "-1000"), flow(365, "800")))))
                .isEqualByComparingTo("-0.2000");
    }

    @Test
    void flowsOrderDoesNotMatter() {
        assertThat(rounded(Xirr.rate(List.of(flow(365, "1100"), flow(0, "-1000")))))
                .isEqualByComparingTo("0.1000");
    }

    @Test
    void aRateNewtonCannotReachIsFoundByBisection() {
        // Newton from 10% overshoots below −1 on a near-total loss; bisection still finds −99%.
        assertThat(rounded(Xirr.rate(List.of(flow(0, "-1000"), flow(365, "10")))))
                .isEqualByComparingTo("-0.9900");
    }

    @Test
    void noRateWithoutFlowsOfBothSigns() {
        assertThat(Xirr.rate(List.of(flow(0, "1000"), flow(365, "1100")))).isEmpty();
        assertThat(Xirr.rate(List.of(flow(0, "-1000"), flow(365, "-1100")))).isEmpty();
    }

    @Test
    void noRateWithFewerThanTwoFlows() {
        assertThat(Xirr.rate(List.of(flow(0, "-1000")))).isEmpty();
        assertThat(Xirr.rate(List.of(flow(0, "-1000"), flow(30, "0")))).isEmpty();
        assertThat(Xirr.rate(List.of())).isEmpty();
    }

    @Test
    void noRateOutsideTheSearchInterval() {
        // Doubling in a day is an annual rate far above 1000%: no root in [−0.9999, 10].
        assertThat(Xirr.rate(List.of(flow(0, "-1000"), flow(1, "2000")))).isEmpty();
    }
}
