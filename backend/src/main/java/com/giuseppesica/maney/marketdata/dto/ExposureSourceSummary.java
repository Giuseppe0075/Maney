package com.giuseppesica.maney.marketdata.dto;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;

/** For the instrument list: which issuer page the weights come from, and why its last read failed (null if it did not). */
public record ExposureSourceSummary(ExposureIssuer issuer, String error) {}
