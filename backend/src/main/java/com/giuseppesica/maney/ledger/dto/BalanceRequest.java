package com.giuseppesica.maney.ledger.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

/** "On {@code date} this account held {@code balance}": used for opening balances and reconciliation. */
public record BalanceRequest(
        @NotNull @Digits(integer = 15, fraction = 2) BigDecimal balance,
        @NotNull LocalDate date) {}
