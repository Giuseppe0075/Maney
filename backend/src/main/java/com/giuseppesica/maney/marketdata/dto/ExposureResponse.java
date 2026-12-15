package com.giuseppesica.maney.marketdata.dto;

import com.giuseppesica.maney.marketdata.model.ExposureOrigin;
import java.time.Instant;
import java.util.List;

/**
 * An instrument's weights, each list by weight descending; {@code updatedAt} is null when never saved. {@code source}
 * is the issuer page the weights are read from, null when they are typed by hand (docs/exposure-sources.md). Each
 * dimension's origin is null when it has no weights; {@code justEtfUrl} is the justETF page of the fund when a
 * dimension comes from there or the fund is read from justETF automatically. {@code automatic} is the state of those
 * automatic reads: non-null exactly when the instrument is unlinked and an equity or bond fund.
 */
public record ExposureResponse(
        Long instrumentId,
        Instant updatedAt,
        List<ExposureWeight> countries,
        List<ExposureWeight> sectors,
        ExposureSourceResponse source,
        ExposureOrigin countriesOrigin,
        ExposureOrigin sectorsOrigin,
        String justEtfUrl,
        ExposureAutomaticResponse automatic) {}
