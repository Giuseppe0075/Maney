package com.giuseppesica.maney.marketdata.dto;

import java.time.Instant;
import java.time.LocalDate;

/**
 * The automatic reads of an unlinked equity or bond fund's justETF profile, by its ISIN (docs/exposure-sources.md):
 * {@code asOf} is justETF's date of the weights, {@code fetchedAt} the last attempt (null before the first) and
 * {@code error} why it failed (null after a success, or when justETF does not cover the fund).
 */
public record ExposureAutomaticResponse(LocalDate asOf, Instant fetchedAt, String error) {}
