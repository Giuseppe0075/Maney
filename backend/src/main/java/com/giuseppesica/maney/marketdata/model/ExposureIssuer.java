package com.giuseppesica.maney.marketdata.model;

/** The fund issuers whose product pages Maney reads country and sector weights from (docs/exposure-sources.md). */
public enum ExposureIssuer {
    ISHARES,
    VANGUARD,
    INVESCO,
    /** justETF's profile page, by ISIN: the main source for other issuers, and the filler of gaps. */
    JUSTETF
}
