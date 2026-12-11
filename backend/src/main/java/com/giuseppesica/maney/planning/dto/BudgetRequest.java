package com.giuseppesica.maney.planning.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/**
 * A monthly budget in EUR. {@code categoryId} is a top-level category of the user, or null for the total of all
 * expenses. Months are {@code yyyy-MM}; {@code toMonth} null means open-ended. {@code rollover} defaults to false.
 */
public record BudgetRequest(
        Long categoryId,

        @NotNull @Positive @Digits(integer = 15, fraction = 2)
        BigDecimal amount,

        @NotNull @Pattern(regexp = MONTH) String fromMonth,
        @Pattern(regexp = MONTH) String toMonth,
        Boolean rollover) {

    static final String MONTH = "\\d{4}-\\d{2}";
}
