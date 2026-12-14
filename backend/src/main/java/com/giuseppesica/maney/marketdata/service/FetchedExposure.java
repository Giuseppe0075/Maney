package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * What an issuer page says: its ISIN and both dimensions, keyed like {@code instrument_exposure} (ISO country codes,
 * {@code Sector} names) with the page's weights as they are, before normalization.
 */
public record FetchedExposure(String isin, Dimension countries, Dimension sectors) {

    /**
     * One dimension: the issuer's date and the weights, or a {@code problem} (e.g. a label Maney cannot map). A problem
     * fails the fetch only if the dimension is used: sectors are ignored for non-equity funds.
     */
    public record Dimension(LocalDate asOf, Map<String, BigDecimal> weights, String problem) {

        public static final Dimension EMPTY = new Dimension(null, Map.of(), null);

        public Dimension {
            weights = Map.copyOf(weights);
        }

        public static Dimension failed(String problem) {
            return new Dimension(null, Map.of(), problem);
        }

        public boolean isEmpty() {
            return weights.isEmpty() && problem == null;
        }
    }
}
