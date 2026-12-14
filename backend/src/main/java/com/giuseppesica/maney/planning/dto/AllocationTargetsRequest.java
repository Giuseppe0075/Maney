package com.giuseppesica.maney.planning.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/**
 * The whole set of targets, replacing the current one. Keys are all asset classes ({@code EQUITY}, {@code BOND},
 * {@code COMMODITY}, {@code MONEY_MARKET}, {@code OTHER}) or all {@code instrument:<id>}; percentages sum to 100
 * (± 0.01). An empty list clears the targets. {@code liquidityTarget} (EUR to keep as cash) is cleared when null.
 */
public record AllocationTargetsRequest(
        @NotNull @Size(max = 100) List<@Valid @NotNull Entry> targets,

        @PositiveOrZero @Digits(integer = 15, fraction = 2) BigDecimal liquidityTarget) {

    public record Entry(
            @NotBlank @Size(max = 40) String key,

            @NotNull @Positive @DecimalMax("100") @Digits(integer = 3, fraction = 4)
            BigDecimal targetPct) {}
}
