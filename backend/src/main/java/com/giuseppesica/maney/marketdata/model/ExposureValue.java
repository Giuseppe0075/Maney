package com.giuseppesica.maney.marketdata.model;

import java.math.BigDecimal;

/** A stored weight read as a value, not a managed entity, so the rows can still be replaced in the same transaction. */
public record ExposureValue(ExposureDimension dimension, String key, BigDecimal weight) {}
