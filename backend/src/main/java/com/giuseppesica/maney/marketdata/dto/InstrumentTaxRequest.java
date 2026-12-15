package com.giuseppesica.maney.marketdata.dto;

import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/** The user's own settings of an instrument in their list: the tax rate (a fraction) and how Italian tax treats it. */
public record InstrumentTaxRequest(
        @NotNull @DecimalMin("0") @DecimalMax("1") @Digits(integer = 1, fraction = 4)
        BigDecimal taxRate,

        @NotNull TaxTreatment taxTreatment) {}
