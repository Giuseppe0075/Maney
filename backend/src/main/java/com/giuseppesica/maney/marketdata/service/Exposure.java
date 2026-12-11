package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.util.Map;

/**
 * An instrument's weights in percent, for other packages: countries by ISO 3166-1 alpha-2 code, sectors by
 * {@code Sector} name. An empty map means the instrument is not classified for that dimension.
 */
public record Exposure(Map<String, BigDecimal> countries, Map<String, BigDecimal> sectors) {

    public static final Exposure NONE = new Exposure(Map.of(), Map.of());
}
