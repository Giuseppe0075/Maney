package com.giuseppesica.maney.importer.dto;

import java.util.List;

/**
 * Result of a manual price-history import; with {@code dryRun} nothing was saved. {@code replaced} counts provider
 * closes (or, with {@code overwrite}, imported ones) that were replaced; {@code skipped} counts rows kept out because a
 * manual or sheet close already exists for that day.
 */
public record PriceImportReport(
        boolean dryRun,
        int rowsRead,
        int inserted,
        int replaced,
        int skipped,
        List<PriceImportInstrument> instruments,
        List<RowIssue> errors,
        List<RowIssue> warnings) {}
