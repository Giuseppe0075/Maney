package com.giuseppesica.maney.planning.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Overrides for one occurrence; every field is optional and defaults to the template's (the date to the due date).
 * {@code accountId} replaces the template's {@code accountId} (the source, or the destination of an income).
 */
public record ConfirmRequest(
        @Positive @Digits(integer = 15, fraction = 2) BigDecimal amount,
        LocalDate date,
        Long accountId,
        @Size(max = 255) String note) {}
