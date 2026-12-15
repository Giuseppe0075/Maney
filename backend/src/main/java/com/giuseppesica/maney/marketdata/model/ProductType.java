package com.giuseppesica.maney.marketdata.model;

/** What kind of product an instrument is, as the server resolved it from its ISIN (docs/shared-instruments.md). */
public enum ProductType {
    ETF,
    ETC,
    ETN,
    STOCK,
    OTHER
}
