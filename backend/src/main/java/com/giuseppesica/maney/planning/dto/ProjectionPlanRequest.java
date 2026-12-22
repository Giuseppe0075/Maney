package com.giuseppesica.maney.planning.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

/** The whole plan, replacing the saved one. {@code monthly} null: the usual amount; {@code goal} null: no goal. */
public record ProjectionPlanRequest(
        @PositiveOrZero @Digits(integer = 15, fraction = 2) BigDecimal monthly,

        @NotNull @DecimalMin("-10") @DecimalMax("20") @Digits(integer = 2, fraction = 2)
        BigDecimal rate,

        @NotNull @Min(1) @Max(50) Integer years,

        @Positive @Digits(integer = 15, fraction = 2) BigDecimal goal) {}
