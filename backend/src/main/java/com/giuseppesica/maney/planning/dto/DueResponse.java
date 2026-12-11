package com.giuseppesica.maney.planning.dto;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * {@code autoPosted}: the occurrences this call created for auto-post templates (undo = delete the transaction).
 * {@code due}: the occurrences due on or before {@code date} waiting for confirm or skip, oldest first.
 */
public record DueResponse(LocalDate date, List<AutoPosted> autoPosted, List<DueItem> due) {

    public record AutoPosted(
            Long templateId,
            String name,
            LocalDate dueOn,
            Long transactionId,
            TransactionKind kind,
            BigDecimal amount,
            String currency) {}

    /**
     * {@code problem} is set when an auto-post template could not be posted (e.g. its accounts no longer fit the kind):
     * the occurrence is then left here for the user.
     */
    public record DueItem(
            Long templateId,
            String name,
            TransactionKind kind,
            LocalDate dueOn,
            BigDecimal amount,
            String currency,
            Long accountId,
            Long toAccountId,
            Long categoryId,
            String note,
            List<String> tags,
            boolean autoPost,
            String problem) {}
}
