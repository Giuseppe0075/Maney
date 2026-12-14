package com.giuseppesica.maney.marketdata.service;

/**
 * The site has no weights for this fund (its page or data is gone, or it publishes none): not a failure when justETF
 * is only asked to fill a gap.
 */
public class ExposureNoDataException extends ExposureFetchException {

    public ExposureNoDataException(String message) {
        super(message);
    }
}
