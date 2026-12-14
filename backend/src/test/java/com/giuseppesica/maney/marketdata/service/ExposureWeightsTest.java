package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ExposureWeightsTest {

    private static Map<String, BigDecimal> weights(Object... keysAndValues) {
        Map<String, BigDecimal> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], new BigDecimal((String) keysAndValues[i + 1]));
        }
        return map;
    }

    private static BigDecimal sum(Map<String, BigDecimal> weights) {
        return weights.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void roundsToTwoDecimalsWithLargestRemainderHeaviestFirst() {
        // Vanguard's sector weights: exact total 99.98277, so the rounded ones add up to 99.98.
        Map<String, BigDecimal> result = ExposureWeights.normalize(weights(
                "MATERIALS", "3.11977",
                "UTILITIES", "2.66303",
                "COMMUNICATION_SERVICES", "3.18238",
                "INFORMATION_TECHNOLOGY", "33.47333",
                "ENERGY", "4.62661",
                "REAL_ESTATE", "1.72867",
                "CONSUMER_DISCRETIONARY", "10.91208",
                "FINANCIALS", "15.0744",
                "CONSUMER_STAPLES", "4.15508",
                "INDUSTRIALS", "12.23729",
                "HEALTH_CARE", "8.81013"));

        assertThat(result.keySet())
                .containsExactly(
                        "INFORMATION_TECHNOLOGY",
                        "FINANCIALS",
                        "INDUSTRIALS",
                        "CONSUMER_DISCRETIONARY",
                        "HEALTH_CARE",
                        "ENERGY",
                        "CONSUMER_STAPLES",
                        "COMMUNICATION_SERVICES",
                        "MATERIALS",
                        "UTILITIES",
                        "REAL_ESTATE");
        assertThat(result.get("INFORMATION_TECHNOLOGY")).isEqualTo("33.47");
        assertThat(result.get("MATERIALS")).isEqualTo("3.12");
        assertThat(result.get("HEALTH_CARE")).isEqualTo("8.81");
        assertThat(result.values()).allMatch(w -> w.scale() == 2);
        assertThat(sum(result)).isEqualTo("99.98");
    }

    @Test
    void aDimensionOverOneHundredIsScaledToExactlyOneHundred() {
        Map<String, BigDecimal> result = ExposureWeights.normalize(weights("US", "60.1", "JP", "30.1", "GB", "10.1"));
        assertThat(sum(result)).isEqualByComparingTo("100");
        assertThat(result)
                .containsExactly(
                        Map.entry("US", new BigDecimal("59.92")),
                        Map.entry("JP", new BigDecimal("30.01")),
                        Map.entry("GB", new BigDecimal("10.07")));

        Map<String, BigDecimal> thirds = ExposureWeights.normalize(weights("A", "50", "B", "50", "C", "50"));
        assertThat(thirds)
                .containsExactly(
                        Map.entry("A", new BigDecimal("33.34")),
                        Map.entry("B", new BigDecimal("33.33")),
                        Map.entry("C", new BigDecimal("33.33")));
        assertThat(sum(thirds)).isEqualByComparingTo("100");
    }

    @Test
    void negativeZeroAndVanishingWeightsAreDropped() {
        Map<String, BigDecimal> result = ExposureWeights.normalize(
                weights("US", "70", "JP", "0", "GB", "-0.5", "FR", "0.004", "DE", "7.7299999999999995"));
        assertThat(result)
                .containsExactly(Map.entry("US", new BigDecimal("70.00")), Map.entry("DE", new BigDecimal("7.73")));
        assertThat(ExposureWeights.normalize(weights("US", "0", "JP", "-1"))).isEmpty();
        assertThat(ExposureWeights.normalize(Map.of())).isEmpty();
    }

    @Test
    void theSumNeverExceedsOneHundred() {
        Map<String, BigDecimal> result =
                ExposureWeights.normalize(weights("A", "33.335", "B", "33.335", "C", "33.335"));
        assertThat(sum(result)).isLessThanOrEqualTo(new BigDecimal("100"));
        assertThat(sum(result)).isEqualByComparingTo("100");
    }
}
