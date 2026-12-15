package com.giuseppesica.maney.investments.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.investments.service.CapitalGainsTax.Estimate;
import com.giuseppesica.maney.investments.service.CapitalGainsTax.Gain;
import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class CapitalGainsTaxTest {

    private static Gain fund(String gain, String rate) {
        return new Gain(new BigDecimal(gain), new BigDecimal(rate), TaxTreatment.FUND);
    }

    private static Gain other(String gain) {
        return new Gain(new BigDecimal(gain), new BigDecimal("0.26"), TaxTreatment.OTHER);
    }

    private static List<String> taxes(Estimate estimate) {
        return estimate.taxes().stream().map(BigDecimal::toPlainString).toList();
    }

    @Test
    void fundGainsAreTaxedAloneWhateverTheLosses() {
        Estimate estimate = CapitalGainsTax.estimate(
                List.of(fund("200.00", "0.26"), fund("80.00", "0.125"), fund("-300.00", "0.26"), other("-50.00")));

        assertThat(taxes(estimate)).containsExactly("52.00", "10.00", "0.00", "0.00");
        // Nothing absorbs the 350 of losses.
        assertThat(estimate.offsettableLosses()).isEqualByComparingTo("350.00");
        assertThat(estimate.lossTaxCredit()).isEqualByComparingTo("91.00");
    }

    @Test
    void otherGainsAreTaxedOnWhatTheLossesLeave() {
        // Losses 300 (a fund's and an ETC's) against 500 of ETC gains: 40% of each gain is taxed.
        Estimate estimate = CapitalGainsTax.estimate(
                List.of(other("500.00"), other("-100.00"), fund("-200.00", "0.26"), fund("100.00", "0.26")));

        assertThat(taxes(estimate)).containsExactly("52.00", "0.00", "0.00", "26.00");
        assertThat(estimate.offsettableLosses()).isEqualByComparingTo("0.00");
        assertThat(estimate.lossTaxCredit()).isEqualByComparingTo("0.00");
    }

    @Test
    void lossesLargerThanTheOtherGainsLeaveOffsettableLosses() {
        Estimate estimate =
                CapitalGainsTax.estimate(List.of(other("100.00"), fund("-200.00", "0.26"), fund("300.00", "0.26")));

        assertThat(taxes(estimate)).containsExactly("0.00", "0.00", "78.00");
        assertThat(estimate.offsettableLosses()).isEqualByComparingTo("100.00");
        assertThat(estimate.lossTaxCredit()).isEqualByComparingTo("26.00");
    }

    @Test
    void otherTaxesAreRoundedSoTheyAddUpToTheirExactTotal() {
        // Taxable 200.02 - 180 = 20.02, so 5.2052 in all: 2.6021 + 2.6031 rounded one by one would give 5.20.
        Estimate estimate = CapitalGainsTax.estimate(List.of(other("99.99"), other("100.03"), fund("-180.00", "0.26")));

        assertThat(taxes(estimate)).containsExactly("2.60", "2.61", "0.00");
    }

    @Test
    void roundTogetherGivesTheMissingCentsToTheLargestRemainders() {
        List<BigDecimal> rounded = CapitalGainsTax.roundTogether(
                List.of(new BigDecimal("0.004"), new BigDecimal("0.004"), new BigDecimal("0.004")));

        assertThat(rounded).extracting(BigDecimal::toPlainString).containsExactly("0.01", "0.00", "0.00");
        assertThat(CapitalGainsTax.roundTogether(List.of())).isEmpty();
    }

    @Test
    void zeroGainsAndNoGainsCostNothing() {
        Estimate estimate = CapitalGainsTax.estimate(List.of(other("0.00"), fund("0.00", "0.26")));
        assertThat(taxes(estimate)).containsExactly("0.00", "0.00");
        assertThat(estimate.offsettableLosses()).isEqualByComparingTo("0.00");

        Estimate empty = CapitalGainsTax.estimate(List.of());
        assertThat(empty.taxes()).isEmpty();
        assertThat(empty.lossTaxCredit()).isEqualByComparingTo("0.00");
    }
}
