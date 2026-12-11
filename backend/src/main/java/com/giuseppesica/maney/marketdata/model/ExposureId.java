package com.giuseppesica.maney.marketdata.model;

import java.io.Serializable;

public record ExposureId(Long instrumentId, ExposureDimension dimension, String key) implements Serializable {}
