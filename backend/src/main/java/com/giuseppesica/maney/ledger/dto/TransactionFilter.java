package com.giuseppesica.maney.ledger.dto;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.time.LocalDate;

/**
 * Optional filters for the transaction list, bound from query parameters. {@code categoryId} also matches its
 * subcategories; {@code q} searches the note.
 */
public record TransactionFilter(
        LocalDate from, LocalDate to, Long accountId, Long categoryId, String tag, TransactionKind kind, String q) {}
