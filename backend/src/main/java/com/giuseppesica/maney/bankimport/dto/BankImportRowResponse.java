package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.RowStatus;
import com.giuseppesica.maney.bankimport.model.SuggestionSource;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A staged row. {@code amount} is signed (negative leaves the account). {@code duplicateOf} is the ledger transaction
 * the row probably repeats; {@code possibleDuplicate} is true when that one looks hand-entered and the row is still to
 * review. {@code merchant} is the normalized text a "remember" rule would use.
 */
public record BankImportRowResponse(
        Long id,
        int rowNumber,
        LocalDate date,
        BigDecimal amount,
        String currency,
        String description,
        String counterparty,
        String externalId,
        RowStatus status,
        TransactionKind kind,
        Long categoryId,
        Long transferAccountId,
        String note,
        List<String> tags,
        SuggestionSource suggestionSource,
        Long suggestedRuleId,
        Long duplicateOf,
        boolean possibleDuplicate,
        Long transactionId,
        String merchant) {}
