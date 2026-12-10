package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.time.LocalDate;

/** A reference exchange rate: {@code rate} units of {@code currency} per 1 EUR on {@code date}. */
public record ReferenceRate(LocalDate date, String currency, BigDecimal rate) {}
