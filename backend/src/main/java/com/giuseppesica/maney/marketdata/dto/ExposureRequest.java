package com.giuseppesica.maney.marketdata.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Typed weights: each list replaces its dimension, an empty list clears it, and a missing (null) list leaves it as it
 * is. While the instrument is linked, only the dimensions its page does not publish may be sent; clearing one gives it
 * back to justETF (docs/exposure-sources.md, "Gaps").
 */
public record ExposureRequest(
        @Size(max = ExposureRequest.MAX_ENTRIES) List<@NotNull @Valid ExposureWeight> countries,
        @Size(max = ExposureRequest.MAX_ENTRIES) List<@NotNull @Valid ExposureWeight> sectors) {

    public static final int MAX_ENTRIES = 100;
}
