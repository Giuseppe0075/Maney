package com.giuseppesica.maney.reporting.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.service.CountryInfo;
import com.giuseppesica.maney.marketdata.service.Exposure;
import com.giuseppesica.maney.reporting.dto.ExposureReportResponse.Dimension;
import com.giuseppesica.maney.reporting.dto.ExposureReportResponse.Share;
import com.giuseppesica.maney.reporting.dto.ExposureReportResponse.Slice;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Splits positions' values across countries, regions, sectors and currencies (docs/phase-7-analysis.md,
 * {@code GET /reports/exposure}):
 * <ul>
 *   <li>a position's value is split by its weights; what they leave out of 100 goes to {@value #OTHER} (weights
 *       adding up to a little more than 100, as factsheets round, are scaled down to 100);</li>
 *   <li>a position without weights for a dimension goes to its {@code unclassified}; for sectors, a non-equity one
 *       without weights is one slice named after its asset class instead;</li>
 *   <li>regions and currencies come from the country split, {@value #OTHER} staying {@value #OTHER};</li>
 *   <li>slices are rounded to cents and the rounding difference goes on the largest one, so slices plus
 *       {@code unclassified} add up to the total exactly.</li>
 * </ul>
 */
final class ExposureSplitter {

    static final String OTHER = "OTHER";
    static final String ASSET_CLASS_PREFIX = "ASSET_CLASS_";
    static final List<String> DIMENSIONS = List.of("COUNTRY", "REGION", "SECTOR", "CURRENCY");

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** Slices by value descending, {@value #OTHER} last, ties by key. */
    static final Comparator<Slice> ORDER = Comparator.comparing(
                    (Slice s) -> s.key().equals(OTHER))
            .thenComparing(Slice::value, Comparator.reverseOrder())
            .thenComparing(Slice::key);

    /** A valued position: its value in EUR (cents), asset class and weights. */
    record Holding(BigDecimal value, AssetClass assetClass, Exposure exposure) {

        boolean hasCountries() {
            return !exposure.countries().isEmpty();
        }

        /** Whether it lands in a sector slice: it has sector weights, or it is not equity. */
        boolean hasSectors() {
            return !exposure.sectors().isEmpty() || assetClass != AssetClass.EQUITY;
        }
    }

    private ExposureSplitter() {}

    /** The four dimensions, keyed as {@link #DIMENSIONS}; {@code total} must be the sum of the holdings' values. */
    static Map<String, Dimension> split(List<Holding> holdings, BigDecimal total) {
        Accumulator country = new Accumulator();
        Accumulator region = new Accumulator();
        Accumulator sector = new Accumulator();
        Accumulator currency = new Accumulator();
        for (Holding h : holdings) {
            if (h.hasCountries()) {
                Map<String, BigDecimal> byCountry =
                        shares(h.value(), h.exposure().countries());
                country.addAll(byCountry, Function.identity());
                region.addAll(
                        byCountry,
                        c -> c.equals(OTHER) ? OTHER : CountryInfo.region(c).name());
                currency.addAll(byCountry, c -> c.equals(OTHER) ? OTHER : CountryInfo.currency(c));
            } else {
                country.unclassified(h.value());
                region.unclassified(h.value());
                currency.unclassified(h.value());
            }
            if (!h.exposure().sectors().isEmpty()) {
                sector.addAll(shares(h.value(), h.exposure().sectors()), Function.identity());
            } else if (h.assetClass() != AssetClass.EQUITY) {
                sector.add(ASSET_CLASS_PREFIX + h.assetClass().name(), h.value());
            } else {
                sector.unclassified(h.value());
            }
        }
        Map<String, Dimension> result = new LinkedHashMap<>();
        result.put("COUNTRY", country.toDimension(total));
        result.put("REGION", region.toDimension(total));
        result.put("SECTOR", sector.toDimension(total));
        result.put("CURRENCY", currency.toDimension(total));
        return result;
    }

    /** {@code value} split by percent weights, not rounded, the remainder up to 100 under {@value #OTHER}. */
    static Map<String, BigDecimal> shares(BigDecimal value, Map<String, BigDecimal> weights) {
        BigDecimal sum = weights.values().stream().reduce(ZERO, BigDecimal::add);
        BigDecimal whole = sum.max(HUNDRED);
        Map<String, BigDecimal> shares = new LinkedHashMap<>();
        weights.forEach(
                (key, weight) -> shares.put(key, value.multiply(weight).divide(whole, ReportRounding.PRECISION)));
        BigDecimal rest = whole.subtract(sum);
        if (rest.signum() > 0) {
            shares.put(OTHER, value.multiply(rest).divide(whole, ReportRounding.PRECISION));
        }
        return shares;
    }

    private static final class Accumulator {

        private final Map<String, BigDecimal> amounts = new HashMap<>();
        private BigDecimal unclassified = ZERO;

        void add(String key, BigDecimal amount) {
            amounts.merge(key, amount, BigDecimal::add);
        }

        void addAll(Map<String, BigDecimal> shares, Function<String, String> keyOf) {
            shares.forEach((key, amount) -> add(keyOf.apply(key), amount));
        }

        void unclassified(BigDecimal amount) {
            unclassified = unclassified.add(amount);
        }

        Dimension toDimension(BigDecimal total) {
            BigDecimal unclassifiedValue = ReportRounding.money(unclassified);
            Map<String, BigDecimal> rounded = new HashMap<>();
            amounts.forEach((key, amount) -> {
                if (amount.signum() != 0) {
                    rounded.put(key, ReportRounding.money(amount));
                }
            });
            BigDecimal difference = total.subtract(unclassifiedValue)
                    .subtract(rounded.values().stream().reduce(ZERO, BigDecimal::add));
            if (difference.signum() != 0 && !rounded.isEmpty()) {
                // The largest before rounding; a tie goes to the first key.
                String largest = rounded.keySet().stream()
                        .max(Comparator.comparing((String key) -> amounts.get(key))
                                .thenComparing(Comparator.<String>reverseOrder()))
                        .orElseThrow();
                rounded.merge(largest, difference, BigDecimal::add);
            }
            List<Slice> slices = new ArrayList<>();
            rounded.forEach((key, value) -> slices.add(new Slice(key, value, ReportRounding.ratio(value, total))));
            slices.sort(ORDER);
            return new Dimension(slices, new Share(unclassifiedValue, ReportRounding.ratio(unclassifiedValue, total)));
        }
    }
}
