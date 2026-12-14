package com.giuseppesica.maney.ledger.dto;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record TransactionResponse(
        Long id,
        LocalDate date,
        TransactionKind kind,
        BigDecimal amount,
        String currency,
        Long fromAccountId,
        Long toAccountId,
        Long categoryId,
        String note,
        boolean counted,
        List<String> tags,
        /** Imported from a file (the sheet, a bank CSV); false for recurring ones. */
        boolean imported,
        /** Created from a recurring template. */
        boolean recurring,
        /** The trade that owns this BUY/SELL transaction; null for every other kind. */
        Long tradeId) {}
