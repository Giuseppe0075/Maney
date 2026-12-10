package com.giuseppesica.maney.marketdata.service;

/** A price or FX provider could not be reached or answered with something unreadable. */
public class MarketDataUnavailableException extends RuntimeException {

    public MarketDataUnavailableException(String message) {
        super(message);
    }

    public MarketDataUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
