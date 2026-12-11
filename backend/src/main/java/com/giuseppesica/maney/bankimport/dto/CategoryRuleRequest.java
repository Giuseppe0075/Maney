package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.RuleMatch;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * {@code kind} is EXPENSE, INCOME or null (both). Rules are tried by {@code priority} (higher first, default 0), then by
 * how often they were used.
 */
public record CategoryRuleRequest(
        @NotBlank @Size(max = 255) String pattern,
        @NotNull RuleMatch match,
        @NotNull Long categoryId,
        TransactionKind kind,
        @Min(-1000) @Max(1000) Integer priority) {}
