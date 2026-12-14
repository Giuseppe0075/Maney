package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.BankImportStatus;
import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.RowError;
import java.time.Instant;
import java.util.List;

/**
 * An import with its rows. {@code rowsRead} counts the file's data rows; {@code rowsSkipped} those left out for their
 * state; {@code errors} the rows that could not be read; {@code warnings} problems that did not stop a row (e.g. a
 * rule that took too long and was skipped). {@code reconciliation} is null without a balance column.
 * {@code assistantAvailable}: Jev is set up on the server, so {@code POST /{id}/suggest} can be called.
 */
public record BankImportResponse(
        Long id,
        Long accountId,
        String fileName,
        Instant uploadedAt,
        Instant committedAt,
        BankImportStatus status,
        String mappingName,
        BankPreset preset,
        int rowsRead,
        int rowsSkipped,
        ImportCounts counts,
        boolean assistantAvailable,
        List<RowError> errors,
        List<RowError> warnings,
        Reconciliation reconciliation,
        List<BankImportRowResponse> rows) {}
