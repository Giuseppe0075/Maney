package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Turns an issuer's weights into what {@code PUT /exposure} accepts (docs/exposure-sources.md, "Weights"). */
public final class ExposureWeights {

    private static final BigDecimal HUNDRED = new BigDecimal("100.00");
    private static final BigDecimal STEP = new BigDecimal("0.01");

    private ExposureWeights() {}

    /**
     * Drops weights ≤ 0, scales a dimension adding up to more than 100 down to 100, rounds to 2 decimals with the
     * largest-remainder method (so the rounded weights add up to the rounded total, never more than 100), and drops
     * what rounds to 0. Heaviest first, then by key.
     */
    public static Map<String, BigDecimal> normalize(Map<String, BigDecimal> raw) {
        Map<String, BigDecimal> exact = new TreeMap<>();
        raw.forEach((key, weight) -> {
            if (weight != null && weight.signum() > 0) {
                exact.put(key, weight);
            }
        });
        if (exact.isEmpty()) {
            return Map.of();
        }
        BigDecimal total = sum(exact.values());
        if (total.compareTo(HUNDRED) > 0) {
            exact.replaceAll((key, weight) -> weight.multiply(HUNDRED).divide(total, MathContext.DECIMAL64));
        }
        BigDecimal target =
                sum(exact.values()).setScale(2, RoundingMode.HALF_EVEN).min(HUNDRED);
        Map<String, BigDecimal> rounded = new TreeMap<>();
        exact.forEach((key, weight) -> rounded.put(key, weight.setScale(2, RoundingMode.DOWN)));
        int missing = target.subtract(sum(rounded.values())).divide(STEP).intValue();
        List<String> byRemainder = new ArrayList<>(exact.keySet());
        byRemainder.sort(Comparator.comparing((String key) -> exact.get(key).subtract(rounded.get(key)))
                .reversed()
                .thenComparing(Comparator.naturalOrder()));
        for (int i = 0; i < missing && i < byRemainder.size(); i++) {
            rounded.merge(byRemainder.get(i), STEP, BigDecimal::add);
        }
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        rounded.entrySet().stream()
                .filter(e -> e.getValue().signum() > 0)
                .sorted(Map.Entry.<String, BigDecimal>comparingByValue()
                        .reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    private static BigDecimal sum(Iterable<BigDecimal> values) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal value : values) {
            total = total.add(value);
        }
        return total;
    }
}
