package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.RowStatus;
import com.giuseppesica.maney.bankimport.model.SuggestionAlternative;
import com.giuseppesica.maney.bankimport.model.SuggestionSource;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A staged row. {@code amount} is signed (negative leaves the account). {@code duplicateOf} is the ledger transaction
 * the row probably repeats: stored at upload or commit, or, for an import in review, a transfer whose other side was
 * booked since (worked out when the import is read). {@code otherSideImportId}/{@code otherSideRowId} name a transfer row of another import in
 * review that is probably this row's other side (worked out when the import is read). {@code possibleDuplicate} is true
 * when either kind of match is there and the row is not already marked {@code DUPLICATE}. {@code merchant} is the
 * normalized text a "remember" rule would use. {@code suggestionProbability}, {@code suggestionFit} and
 * {@code suggestionAlternatives} come from Jev (docs/jev-suggestions.md): the probability of the suggested category
 * (source JEV only), the probability that any category fits, and the next picks (never null);
 * {@code suggestionUnsure}: Jev answered the row but was not sure (fit or probability below 0.70). {@code userDecided}:
 * the review changed the row's category, kind, transfer account or status, so Jev leaves it alone.
 * {@code merchantCategory}: the merchant's type in words (e.g. "Grocery stores, supermarkets" from a card payment's
 * MCC), when the statement says it.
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
        String merchantCategory,
        RowStatus status,
        TransactionKind kind,
        Long categoryId,
        Long transferAccountId,
        String note,
        List<String> tags,
        SuggestionSource suggestionSource,
        Long suggestedRuleId,
        BigDecimal suggestionProbability,
        BigDecimal suggestionFit,
        List<SuggestionAlternative> suggestionAlternatives,
        boolean suggestionUnsure,
        boolean userDecided,
        Long duplicateOf,
        Long otherSideImportId,
        Long otherSideRowId,
        boolean possibleDuplicate,
        Long transactionId,
        String merchant) {}
