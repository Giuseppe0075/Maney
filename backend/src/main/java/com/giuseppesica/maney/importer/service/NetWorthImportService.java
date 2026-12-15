package com.giuseppesica.maney.importer.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.LiquidityComparison;
import com.giuseppesica.maney.importer.dto.NetWorthImportReport;
import com.giuseppesica.maney.importer.dto.RowIssue;
import com.giuseppesica.maney.reporting.model.NetWorthReference;
import com.giuseppesica.maney.reporting.model.NetWorthReferenceRepository;
import com.giuseppesica.maney.reporting.service.NetWorthService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Imports the sheet's "Storico Patrimonio" tab: each past month's figures become the user's
 * {@code net_worth_reference}, compared with Maney's own month-end liquidity. The instrument columns are read but not
 * stored: daily prices belong to shared instruments and come only from the server's sources
 * (docs/shared-instruments.md). All or nothing: a dry run, or a real import with any error, rolls everything back.
 */
@Service
public class NetWorthImportService {

    private static final ZoneId USER_ZONE = ZoneId.of("Europe/Rome");

    private final NetWorthReferenceRepository references;
    private final NetWorthService netWorthService;
    private final Clock clock;

    public NetWorthImportService(NetWorthReferenceRepository references, NetWorthService netWorthService, Clock clock) {
        this.references = references;
        this.netWorthService = netWorthService;
        this.clock = clock;
    }

    @Transactional
    public NetWorthImportReport importNetWorth(Long userId, String csv, boolean dryRun) {
        if (csv == null || csv.isBlank()) {
            throw new BadRequestException("The file is empty");
        }
        if (csv.length() > SheetImportService.MAX_CHARS) {
            throw new BadRequestException("The file is too large (at most 5 MB)");
        }
        LocalDate today = LocalDate.now(clock.withZone(USER_ZONE));
        NetWorthSheetParser.Result parsed = NetWorthSheetParser.parse(csv, YearMonth.from(today));
        List<RowIssue> errors = new ArrayList<>(parsed.errors());
        List<RowIssue> warnings = new ArrayList<>(parsed.warnings());
        List<NetWorthSheetParser.Month> months = parsed.months();
        if (!parsed.columns().isEmpty()) {
            warnings.add(new RowIssue(
                    0,
                    parsed.columns().size()
                            + " instrument columns were not imported: prices come from the market data sources"));
        }

        if (errors.isEmpty()) {
            for (NetWorthSheetParser.Month month : months) {
                LocalDate first = month.month().atDay(1);
                NetWorthReference reference = references
                        .findByUserIdAndMonth(userId, first)
                        .orElseGet(() -> new NetWorthReference(userId, first));
                reference.set(month.liquidity(), month.investments(), month.invested(), month.total());
                references.save(reference);
            }
        }
        if (!dryRun && !errors.isEmpty()) {
            throw new BadRequestException(errors.size()
                    + " problems in the file: check them with a dry run, fix them in the sheet and import again");
        }
        if (dryRun) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }

        List<LiquidityComparison> comparison = new ArrayList<>();
        Map<YearMonth, Optional<BigDecimal>> liquidity = netWorthService.liquidityAtMonthEnds(
                userId, months.stream().map(NetWorthSheetParser.Month::month).toList());
        for (NetWorthSheetParser.Month month : months) {
            BigDecimal sheet = month.liquidity().setScale(2, RoundingMode.HALF_EVEN);
            BigDecimal maney = liquidity.get(month.month()).orElse(null);
            comparison.add(
                    new LiquidityComparison(month.month(), sheet, maney, maney == null ? null : maney.subtract(sheet)));
        }
        comparison.sort(Comparator.comparing(LiquidityComparison::month));
        errors.sort(Comparator.comparingLong(RowIssue::row));
        warnings.sort(Comparator.comparingLong(RowIssue::row));
        return new NetWorthImportReport(
                dryRun,
                parsed.monthsRead(),
                months.stream()
                        .map(NetWorthSheetParser.Month::month)
                        .min(Comparator.naturalOrder())
                        .orElse(null),
                months.stream()
                        .map(NetWorthSheetParser.Month::month)
                        .max(Comparator.naturalOrder())
                        .orElse(null),
                0,
                months.size(),
                List.of(),
                comparison,
                errors,
                warnings);
    }
}
