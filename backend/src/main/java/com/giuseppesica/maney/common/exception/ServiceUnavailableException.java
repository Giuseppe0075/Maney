package com.giuseppesica.maney.common.exception;

/** An external service Maney depends on (e.g. the price provider) cannot be reached right now (HTTP 503). */
public class ServiceUnavailableException extends RuntimeException {
    public ServiceUnavailableException(String message) {
        super(message);
    }
}
