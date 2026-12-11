package com.giuseppesica.maney.reporting.dto;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The open positions split by country, region, sector and currency, in EUR (docs/phase-7-analysis.md,
 * {@code GET /reports/exposure}). {@code dimensions} is keyed COUNTRY, REGION, SECTOR, CURRENCY, in that order.
 */
public record ExposureReportResponse(
        LocalDate asOf,
        String currency,
        boolean refreshing,
        BigDecimal total,
        Map<String, Dimension> dimensions,
        List<InstrumentEntry> instruments) {

    public ExposureReportResponse withRefreshing(boolean refreshing) {
        return new ExposureReportResponse(asOf, currency, refreshing, total, dimensions, instruments);
    }

    /** The slices plus {@code unclassified} add up to the total exactly. */
    public record Dimension(List<Slice> slices, Share unclassified) {}

    /** {@code weight} is a fraction of the total with 4 decimals (null when the total is 0). */
    public record Slice(String key, BigDecimal value, BigDecimal weight) {}

    public record Share(BigDecimal value, BigDecimal weight) {}

    /**
     * An open position. {@code value} and {@code weight} are null without a quote. {@code countries} and
     * {@code sectors} say whether it is classified for that dimension (so not in its {@code unclassified}): it has
     * weights typed, or, for sectors, it is not an equity instrument.
     */
    public record InstrumentEntry(
            Long instrumentId,
            String name,
            String isin,
            AssetClass assetClass,
            BigDecimal value,
            BigDecimal weight,
            boolean countries,
            boolean sectors) {}
}
