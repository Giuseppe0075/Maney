package com.giuseppesica.maney.importer.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * What an import did, or would do when {@code dryRun}. Rows already imported earlier are counted in
 * {@code duplicates} and skipped. Rows whose category was asked to be left out are counted in {@code skipped} and
 * never checked. {@code categories} lists every category label in the file, to choose which to leave out. A real import
 * is refused while {@code errors} is not empty.
 */
public record ImportReport(
        boolean dryRun,
        int rowsRead,
        int transactions,
        int duplicates,
        int skipped,
        LocalDate firstDate,
        LocalDate lastDate,
        List<String> newAccounts,
        List<String> newCategories,
        List<AccountTotal> accountTotals,
        List<RowIssue> errors,
        List<RowIssue> warnings,
        List<CategoryCount> categories) {}
