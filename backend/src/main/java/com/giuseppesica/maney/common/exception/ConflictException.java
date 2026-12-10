package com.giuseppesica.maney.common.exception;

/** The request conflicts with existing data (HTTP 409), e.g. a duplicate email. */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) {
        super(message);
    }
}
