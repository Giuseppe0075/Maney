package com.giuseppesica.maney.marketdata.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/** A country (ISO 3166-1 alpha-2) or sector ({@code Sector} name) with its weight in percent, 2 decimals at most. */
public record ExposureWeight(
        @NotBlank @Size(max = 32) String key,

        @NotNull @Positive @DecimalMax("100") @Digits(integer = 3, fraction = 2)
        BigDecimal weight) {}
