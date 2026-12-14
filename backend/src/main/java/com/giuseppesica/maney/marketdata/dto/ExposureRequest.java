package com.giuseppesica.maney.marketdata.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Replaces both dimensions of an instrument's exposure; an empty list clears that dimension. */
public record ExposureRequest(
        @NotNull @Size(max = ExposureRequest.MAX_ENTRIES) List<@NotNull @Valid ExposureWeight> countries,
        @NotNull @Size(max = ExposureRequest.MAX_ENTRIES) List<@NotNull @Valid ExposureWeight> sectors) {

    public static final int MAX_ENTRIES = 100;
}
