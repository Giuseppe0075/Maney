package com.giuseppesica.maney.marketdata.service;

/**
 * Reading an issuer page failed: blocked, gone, no data, a label Maney cannot map, another fund's page... The message
 * is shown to the user (and stored as {@code exposure_fetch_error}), so it says what went wrong in plain English.
 */
public class ExposureFetchException extends RuntimeException {

    public ExposureFetchException(String message) {
        super(message, null, false, false);
    }
}
