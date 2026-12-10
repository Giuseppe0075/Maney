package com.giuseppesica.maney.ledger.dto;

import com.giuseppesica.maney.ledger.model.AccountType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** {@code archived} is optional (false when omitted). */
public record AccountRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull AccountType type,

        @NotNull @Pattern(regexp = "[A-Z]{3}", message = "must be an ISO 4217 code such as EUR")
        String currency,

        @Size(max = 100) String institution,
        @Size(max = 255) String note,
        Boolean archived) {}
