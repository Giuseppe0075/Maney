package com.giuseppesica.maney.importer.dto;

import java.time.LocalDate;
import java.util.List;

/** Result of importing the "Log Transazioni" tab; with {@code dryRun} nothing was saved. */
public record TradeImportReport(
        boolean dryRun,
        int rowsRead,
        int trades,
        int duplicates,
        LocalDate firstDate,
        LocalDate lastDate,
        List<String> newInstruments,
        List<PositionPreview> positions,
        List<RowIssue> errors,
        List<RowIssue> warnings) {}
