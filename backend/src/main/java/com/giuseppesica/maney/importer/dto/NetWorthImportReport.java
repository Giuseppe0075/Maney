package com.giuseppesica.maney.importer.dto;

import java.time.YearMonth;
import java.util.List;

/**
 * Result of importing the sheet's "Storico Patrimonio" tab; with {@code dryRun} nothing was saved. {@code months} is
 * the number of month rows read (the current and future months included, though they are skipped); {@code references}
 * the month-end figures stored; {@code firstMonth}/{@code lastMonth} the range of those.
 */
public record NetWorthImportReport(
        boolean dryRun,
        int months,
        YearMonth firstMonth,
        YearMonth lastMonth,
        int pricesStored,
        int references,
        List<NetWorthColumn> instruments,
        List<LiquidityComparison> comparison,
        List<RowIssue> errors,
        List<RowIssue> warnings) {}
