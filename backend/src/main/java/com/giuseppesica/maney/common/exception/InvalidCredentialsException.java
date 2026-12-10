package com.giuseppesica.maney.common.exception;

/** Login failed. The message is always generic so it never reveals whether the email exists (HTTP 401). */
public class InvalidCredentialsException extends RuntimeException {
    public InvalidCredentialsException(String message) {
        super(message);
    }
}
