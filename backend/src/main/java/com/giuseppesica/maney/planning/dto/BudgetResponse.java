package com.giuseppesica.maney.planning.dto;

import java.math.BigDecimal;

/** Months as {@code yyyy-MM}; {@code categoryId} null is the total budget. */
public record BudgetResponse(
        Long id,
        Long categoryId,
        String categoryName,
        String categoryEmoji,
        BigDecimal amount,
        String currency,
        String fromMonth,
        String toMonth,
        boolean rollover) {}
