package com.giuseppesica.maney.reporting.service;

import java.math.BigDecimal;
import java.time.LocalDate;

/** An amount of money on a day; what its sign means is up to the calculation that uses it. */
public record DatedAmount(LocalDate date, BigDecimal amount) {}
