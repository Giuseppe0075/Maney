package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.RuleMatch;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.time.Instant;

public record CategoryRuleResponse(
        Long id,
        String pattern,
        RuleMatch match,
        Long categoryId,
        TransactionKind kind,
        int priority,
        int hits,
        Instant lastUsedAt) {}
