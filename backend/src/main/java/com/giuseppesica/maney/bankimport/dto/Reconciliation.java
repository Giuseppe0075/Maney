package com.giuseppesica.maney.bankimport.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * The statement's closing balance (from the file's balance column) on {@code date}. Once the import is committed,
 * {@code maneyBalance} is the account's balance at the end of that date and {@code difference} = statement − Maney;
 * both are null before the commit.
 */
public record Reconciliation(
        BigDecimal statementBalance, LocalDate date, BigDecimal maneyBalance, BigDecimal difference) {}
