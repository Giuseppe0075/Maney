package com.giuseppesica.maney.common.exception;

/** Too many failed attempts; the client must wait before retrying (HTTP 429). */
public class TooManyRequestsException extends RuntimeException {
    public TooManyRequestsException(String message) {
        super(message);
    }
}
