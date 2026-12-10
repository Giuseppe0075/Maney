package com.giuseppesica.maney.importer.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * What an import did, or would do when {@code dryRun}. Rows already imported earlier are counted in
 * {@code duplicates} and skipped. A real import is refused while {@code errors} is not empty.
 */
public record ImportReport(
        boolean dryRun,
        int rowsRead,
        int transactions,
        int duplicates,
        LocalDate firstDate,
        LocalDate lastDate,
        List<String> newAccounts,
        List<String> newCategories,
        List<AccountTotal> accountTotals,
        List<RowIssue> errors,
        List<RowIssue> warnings) {}
