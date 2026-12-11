package com.giuseppesica.maney.reporting.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.service.Exposure;
import com.giuseppesica.maney.reporting.dto.ExposureReportResponse.Dimension;
import com.giuseppesica.maney.reporting.dto.ExposureReportResponse.Share;
import com.giuseppesica.maney.reporting.dto.ExposureReportResponse.Slice;
import com.giuseppesica.maney.reporting.service.ExposureSplitter.Holding;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ExposureSplitterTest {

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static Slice slice(String key, String value, String weight) {
        return new Slice(key, d(value), weight == null ? null : d(weight));
    }

    /** Values add up to the total exactly. */
    private static void assertAddsUp(Dimension dimension, BigDecimal total) {
        BigDecimal sum = dimension.slices().stream()
                .map(Slice::value)
                .reduce(dimension.unclassified().value(), BigDecimal::add);
        assertThat(sum).isEqualByComparingTo(total);
    }

    @Test
    void sharesPutWhatTheWeightsLeaveOutUnderOther() {
        assertThat(ExposureSplitter.shares(d("1000"), Map.of("US", d("60"), "JP", d("10"))))
                .containsOnlyKeys("US", "JP", "OTHER")
                .hasEntrySatisfying("US", v -> assertThat(v).isEqualByComparingTo("600"))
                .hasEntrySatisfying("JP", v -> assertThat(v).isEqualByComparingTo("100"))
                .hasEntrySatisfying("OTHER", v -> assertThat(v).isEqualByComparingTo("300"));
    }

    @Test
    void weightsOverOneHundredFromRoundingAreScaledDown() {
        assertThat(ExposureSplitter.shares(d("100.04"), Map.of("US", d("60.02"), "JP", d("40.02"))))
                .containsOnlyKeys("US", "JP")
                .hasEntrySatisfying("US", v -> assertThat(v).isEqualByComparingTo("60.02"))
                .hasEntrySatisfying("JP", v -> assertThat(v).isEqualByComparingTo("40.02"));
    }

    @Test
    void splitsPartlyClassifiedUnclassifiedAndNonEquityPositions() {
        Holding world = new Holding(
                d("1200.00"),
                AssetClass.EQUITY,
                new Exposure(
                        Map.of("US", d("60"), "DE", d("20"), "JP", d("10")),
                        Map.of("INFORMATION_TECHNOLOGY", d("30"), "FINANCIALS", d("20"))));
        Holding emerging = new Holding(d("500.00"), AssetClass.EQUITY, Exposure.NONE);
        Holding gold = new Holding(d("300.00"), AssetClass.COMMODITY, Exposure.NONE);
        BigDecimal total = d("2000.00");

        Map<String, Dimension> split = ExposureSplitter.split(List.of(world, emerging, gold), total);

        assertThat(split).containsOnlyKeys("COUNTRY", "REGION", "SECTOR", "CURRENCY");
        assertThat(split.keySet()).containsExactly("COUNTRY", "REGION", "SECTOR", "CURRENCY");
        Share unclassified = new Share(d("800.00"), d("0.4000"));
        assertThat(split.get("COUNTRY"))
                .isEqualTo(new Dimension(
                        List.of(
                                slice("US", "720.00", "0.3600"),
                                slice("DE", "240.00", "0.1200"),
                                slice("JP", "120.00", "0.0600"),
                                slice("OTHER", "120.00", "0.0600")),
                        unclassified));
        assertThat(split.get("REGION"))
                .isEqualTo(new Dimension(
                        List.of(
                                slice("NORTH_AMERICA", "720.00", "0.3600"),
                                slice("EUROPE", "240.00", "0.1200"),
                                slice("JAPAN", "120.00", "0.0600"),
                                slice("OTHER", "120.00", "0.0600")),
                        unclassified));
        assertThat(split.get("CURRENCY"))
                .isEqualTo(new Dimension(
                        List.of(
                                slice("USD", "720.00", "0.3600"),
                                slice("EUR", "240.00", "0.1200"),
                                slice("JPY", "120.00", "0.0600"),
                                slice("OTHER", "120.00", "0.0600")),
                        unclassified));
        // OTHER is last even when it is the largest slice.
        assertThat(split.get("SECTOR"))
                .isEqualTo(new Dimension(
                        List.of(
                                slice("INFORMATION_TECHNOLOGY", "360.00", "0.1800"),
                                slice("ASSET_CLASS_COMMODITY", "300.00", "0.1500"),
                                slice("FINANCIALS", "240.00", "0.1200"),
                                slice("OTHER", "600.00", "0.3000")),
                        new Share(d("500.00"), d("0.2500"))));
        split.values().forEach(dimension -> assertAddsUp(dimension, total));
    }

    @Test
    void typedSectorsOfANonEquityInstrumentReplaceItsAssetClassSlice() {
        Holding bonds =
                new Holding(d("100.00"), AssetClass.BOND, new Exposure(Map.of(), Map.of("FINANCIALS", d("100"))));

        Dimension sector = ExposureSplitter.split(List.of(bonds), d("100.00")).get("SECTOR");

        assertThat(sector.slices()).containsExactly(slice("FINANCIALS", "100.00", "1.0000"));
    }

    @Test
    void theRoundingDifferenceGoesOnTheLargestSlice() {
        // 50% of 100.01 is 50.005 twice, rounded half-even to 50.00 twice: one cent goes on the largest slice (a tie,
        // broken by key).
        Holding a = new Holding(
                d("100.01"), AssetClass.EQUITY, new Exposure(Map.of("US", d("50"), "JP", d("50")), Map.of()));
        // Thirds of 10.00 round to 3.33 three times: the missing cent goes on the largest before rounding.
        Holding b = new Holding(
                d("10.00"),
                AssetClass.EQUITY,
                new Exposure(Map.of(), Map.of("ENERGY", d("33.33"), "UTILITIES", d("33.33"), "MATERIALS", d("33.34"))));
        BigDecimal total = d("110.01");

        Map<String, Dimension> split = ExposureSplitter.split(List.of(a, b), total);

        assertThat(split.get("COUNTRY").slices())
                .containsExactly(slice("JP", "50.01", "0.4546"), slice("US", "50.00", "0.4545"));
        assertThat(split.get("COUNTRY").unclassified()).isEqualTo(new Share(d("10.00"), d("0.0909")));
        assertThat(split.get("SECTOR").slices())
                .containsExactly(
                        slice("MATERIALS", "3.34", "0.0304"),
                        slice("ENERGY", "3.33", "0.0303"),
                        slice("UTILITIES", "3.33", "0.0303"));
        split.values().forEach(dimension -> assertAddsUp(dimension, total));
    }

    @Test
    void nothingHeldGivesEmptyDimensions() {
        Map<String, Dimension> split = ExposureSplitter.split(List.of(), d("0.00"));

        assertThat(split.values())
                .allSatisfy(dimension ->
                        assertThat(dimension).isEqualTo(new Dimension(List.of(), new Share(d("0.00"), null))));
    }
}
