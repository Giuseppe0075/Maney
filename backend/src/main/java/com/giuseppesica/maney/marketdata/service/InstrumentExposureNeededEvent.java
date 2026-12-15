package com.giuseppesica.maney.marketdata.service;

/**
 * An equity or bond fund was created: its countries and sectors are read from justETF by ISIN soon after commit
 * (docs/exposure-sources.md, "Automatic justETF by ISIN").
 */
public record InstrumentExposureNeededEvent(Long instrumentId) {}
