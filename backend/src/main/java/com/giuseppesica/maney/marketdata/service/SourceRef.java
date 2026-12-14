package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;

/**
 * A linked issuer page as stored: the issuer, its product path parts ({@code uk/individual/251882} for iShares,
 * {@code professional/equity/9679} for Vanguard) and the slug. Only {@link ExposureSource}s build URLs from it.
 */
public record SourceRef(ExposureIssuer issuer, String product, String slug) {}
