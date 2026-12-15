package com.giuseppesica.maney.marketdata.dto;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * {@code symbol} (a provider symbol such as IWDA.AS: needed only when the price provider works by symbol) and
 * {@code exchange} are optional; {@code taxRate} is a fraction and defaults to 0.26. {@code taxTreatment} is optional:
 * on create it defaults from the asset class (COMMODITY: OTHER, else FUND), on update null keeps the current one. The
 * ISIN cannot change after creation.
 */
public record InstrumentRequest(
        @NotBlank @ValidIsin String isin,
        @NotBlank @Size(max = 200) String name,

        @Size(max = 32) @Pattern(regexp = SYMBOL_PATTERN, message = "may contain only letters, digits and . ^ = _ -")
        String symbol,

        @Size(max = 32) String exchange,

        @NotNull @Pattern(regexp = "[A-Z]{3}", message = "must be an ISO 4217 code such as EUR")
        String currency,

        @NotNull AssetClass assetClass,

        @DecimalMin("0") @DecimalMax("1") @Digits(integer = 1, fraction = 4)
        BigDecimal taxRate,

        TaxTreatment taxTreatment) {

    /** Characters a provider symbol may contain (symbols end up in log lines). */
    public static final String SYMBOL_PATTERN = "[A-Za-z0-9.^=_-]+";
}
