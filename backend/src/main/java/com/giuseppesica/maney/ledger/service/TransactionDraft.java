package com.giuseppesica.maney.ledger.service;

import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.Tag;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

/**
 * A transaction with its references already resolved to the user's entities. {@code amount} is positive; see
 * {@link com.giuseppesica.maney.ledger.dto.TransactionRequest} for which accounts each kind uses.
 */
public record TransactionDraft(
        LocalDate date,
        TransactionKind kind,
        BigDecimal amount,
        Account from,
        Account to,
        Category category,
        String note,
        Boolean counted,
        Set<Tag> tags,
        String importKey) {}
