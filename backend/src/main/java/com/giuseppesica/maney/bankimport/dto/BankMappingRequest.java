package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.MappingSettings;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * {@code accountId} (optional) is the account the mapping is usually used for; {@code preset} the one it started from
 * (not AUTO, which is only an upload value).
 */
public record BankMappingRequest(
        @NotBlank @Size(max = 100) String name,
        Long accountId,
        BankPreset preset,
        @NotNull @Valid MappingSettings settings) {

    @AssertTrue(message = "AUTO is not a preset a mapping can start from")
    public boolean isPresetStorable() {
        return preset != BankPreset.AUTO;
    }
}
