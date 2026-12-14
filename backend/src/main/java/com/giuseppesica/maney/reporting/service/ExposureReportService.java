package com.giuseppesica.maney.reporting.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.investments.dto.HoldingsResponse;
import com.giuseppesica.maney.investments.service.HoldingsService;
import com.giuseppesica.maney.marketdata.service.Exposure;
import com.giuseppesica.maney.marketdata.service.ExposureService;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.reporting.dto.ExposureReportResponse;
import com.giuseppesica.maney.reporting.dto.ExposureReportResponse.InstrumentEntry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The user's open positions today, valued at the latest quotes as {@code /holdings} does, split by country, region,
 * sector and currency through the instruments' weights (docs/phase-7-analysis.md, {@code GET /reports/exposure}).
 */
@Service
@Transactional(readOnly = true)
public class ExposureReportService {

    private final HoldingsService holdingsService;
    private final ExposureService exposureService;
    private final Clock clock;

    public ExposureReportService(HoldingsService holdingsService, ExposureService exposureService, Clock clock) {
        this.holdingsService = holdingsService;
        this.exposureService = exposureService;
        this.clock = clock;
    }

    public ExposureReportResponse exposure(Long userId) {
        LocalDate asOf = LocalDate.ofInstant(clock.instant(), Valuation.RATE_ZONE);
        List<HoldingsResponse.Position> positions =
                holdingsService.holdings(userId, false).positions();
        Map<Long, Exposure> exposures = exposureService.exposures(
                positions.stream().map(HoldingsResponse.Position::instrumentId).toList());

        List<ExposureSplitter.Holding> valued = positions.stream()
                .filter(p -> p.marketValue() != null)
                .map(p -> holding(p, exposures))
                .toList();
        BigDecimal total = ReportRounding.money(
                valued.stream().map(ExposureSplitter.Holding::value).reduce(ZERO, BigDecimal::add));

        List<InstrumentEntry> instruments = positions.stream()
                .map(p -> {
                    ExposureSplitter.Holding h = holding(p, exposures);
                    return new InstrumentEntry(
                            p.instrumentId(),
                            p.name(),
                            p.isin(),
                            p.assetClass(),
                            p.marketValue(),
                            ReportRounding.ratio(p.marketValue(), total),
                            h.hasCountries(),
                            h.hasSectors());
                })
                .sorted(Comparator.comparing(InstrumentEntry::value, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(InstrumentEntry::name, String.CASE_INSENSITIVE_ORDER))
                .toList();

        return new ExposureReportResponse(
                asOf, PriceService.BASE_CURRENCY, false, total, ExposureSplitter.split(valued, total), instruments);
    }

    private static ExposureSplitter.Holding holding(HoldingsResponse.Position p, Map<Long, Exposure> exposures) {
        return new ExposureSplitter.Holding(
                p.marketValue(),
                p.assetClass(),
                Objects.requireNonNullElse(exposures.get(p.instrumentId()), Exposure.NONE));
    }
}
