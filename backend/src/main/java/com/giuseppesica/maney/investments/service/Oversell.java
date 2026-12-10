package com.giuseppesica.maney.investments.service;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A sell (identified by its ledger transaction) of {@code quantity} on {@code date} that exceeds the quantity
 * {@code held} just before it. Quantities without trailing zeros.
 */
public record Oversell(Long transactionId, LocalDate date, BigDecimal quantity, BigDecimal held) {}
