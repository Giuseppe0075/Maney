package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import java.math.BigDecimal;

/** A user's tax settings of an instrument: the rate as a fraction (0.26) and the treatment. */
public record InstrumentTax(BigDecimal rate, TaxTreatment treatment) {}
