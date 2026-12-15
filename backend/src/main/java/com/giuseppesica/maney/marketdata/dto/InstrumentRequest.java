package com.giuseppesica.maney.marketdata.dto;

import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;

/**
 * Adds an instrument to the user's list by ISIN; everything else about it is found by the server
 * (docs/shared-instruments.md). {@code taxRate} is a fraction and defaults to 0.26; {@code taxTreatment} defaults from
 * the product type (ETC, ETN, share: OTHER; ETF: FUND; otherwise from the asset class).
 */
public record InstrumentRequest(
        @NotBlank @ValidIsin String isin,

        @DecimalMin("0") @DecimalMax("1") @Digits(integer = 1, fraction = 4)
        BigDecimal taxRate,

        TaxTreatment taxTreatment) {}
