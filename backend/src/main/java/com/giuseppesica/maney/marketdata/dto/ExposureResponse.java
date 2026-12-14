package com.giuseppesica.maney.marketdata.dto;

import java.time.Instant;
import java.util.List;

/** An instrument's weights, each list by weight descending; {@code updatedAt} is null when never saved. */
public record ExposureResponse(
        Long instrumentId, Instant updatedAt, List<ExposureWeight> countries, List<ExposureWeight> sectors) {}
