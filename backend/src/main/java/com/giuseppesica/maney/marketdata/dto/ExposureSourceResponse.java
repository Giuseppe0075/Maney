package com.giuseppesica.maney.marketdata.dto;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import java.time.Instant;
import java.time.LocalDate;

/**
 * The linked issuer page: {@code url} is the canonical one Maney rebuilt from the pasted link, {@code asOf} the
 * issuer's date of the weights, {@code fetchedAt} the last attempt and {@code error} why it failed (null after a
 * success).
 */
public record ExposureSourceResponse(
        String url, ExposureIssuer issuer, LocalDate asOf, Instant fetchedAt, String error) {}
