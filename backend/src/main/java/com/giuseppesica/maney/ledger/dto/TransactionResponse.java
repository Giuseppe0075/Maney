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
        boolean imported,
        /** The trade that owns this BUY/SELL transaction; null for every other kind. */
        Long tradeId) {}
