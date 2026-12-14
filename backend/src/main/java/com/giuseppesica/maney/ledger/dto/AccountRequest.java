package com.giuseppesica.maney.ledger.dto;

import com.giuseppesica.maney.ledger.model.AccountType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * {@code archived} is optional (false when omitted). {@code iban} is optional: spaces and case do not matter (it is
 * stored upper case without spaces), blank means none.
 */
public record AccountRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull AccountType type,

        @NotNull @Pattern(regexp = "[A-Z]{3}", message = "must be an ISO 4217 code such as EUR")
        String currency,

        @Size(max = 100) String institution,
        @Size(max = 255) String note,

        @Size(max = 50)
        @Pattern(
                regexp = "\\s*|\\s*[A-Za-z]{2}\\s*\\d\\s*\\d(\\s*[A-Za-z0-9]){10,30}\\s*",
                message = "must be an IBAN such as IT60X0542811101000000123456")
        String iban,

        Boolean archived) {}
