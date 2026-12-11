package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.BankImportStatus;
import com.giuseppesica.maney.bankimport.model.BankPreset;
import java.time.Instant;

/** An import in the history list, without its rows. */
public record BankImportSummary(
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
        int errorCount,
        ImportCounts counts) {}
