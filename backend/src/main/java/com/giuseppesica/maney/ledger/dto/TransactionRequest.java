package com.giuseppesica.maney.ledger.dto;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Which accounts are set depends on the kind: EXPENSE uses {@code fromAccountId}, INCOME {@code toAccountId},
 * TRANSFER both, ADJUSTMENT exactly one of them (from lowers the balance, to raises it). {@code counted} defaults to
 * true for expenses and incomes; transfers and adjustments are never counted.
 */
public record TransactionRequest(
        @NotNull LocalDate date,
        @NotNull TransactionKind kind,

        @NotNull @Positive @Digits(integer = 15, fraction = 2)
        BigDecimal amount,

        Long fromAccountId,
        Long toAccountId,
        Long categoryId,
        @Size(max = 255) String note,
        Boolean counted,
        @Size(max = 20) List<@NotBlank @Size(max = 50) String> tags) {}
