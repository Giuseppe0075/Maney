package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.RowStatus;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * The reviewed state of one row: it replaces the row's status, kind, category, transfer account, note and tags (a null
 * clears them). {@code kind} is EXPENSE, INCOME or TRANSFER; {@code transferAccountId} is the other account of a
 * transfer. With {@code remember} the row's merchant → category becomes a category rule, which also fills in the other
 * uncategorized pending rows of the import that it matches.
 */
public record RowReview(
        @NotNull Long rowId,
        @NotNull RowStatus status,
        @NotNull TransactionKind kind,
        Long categoryId,
        Long transferAccountId,
        @Size(max = 255) String note,
        @Size(max = 20) List<@NotBlank @Size(max = 50) String> tags,
        Boolean remember) {}
