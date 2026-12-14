package com.giuseppesica.maney.marketdata.dto;

import java.time.Instant;
import java.util.List;

/**
 * An instrument's weights, each list by weight descending; {@code updatedAt} is null when never saved. {@code source}
 * is the issuer page the weights are read from, null when they are typed by hand (docs/exposure-sources.md).
 */
public record ExposureResponse(
        Long instrumentId,
        Instant updatedAt,
        List<ExposureWeight> countries,
        List<ExposureWeight> sectors,
        ExposureSourceResponse source) {}
