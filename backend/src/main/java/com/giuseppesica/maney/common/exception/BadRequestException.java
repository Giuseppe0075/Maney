package com.giuseppesica.maney.common.exception;

/** The request is well-formed but breaks a business rule (HTTP 400). */
public class BadRequestException extends RuntimeException {

    private final ErrorCode code;

    public BadRequestException(String message) {
        this(null, message);
    }

    public BadRequestException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    /** The machine-readable reason, or null when the frontend has nothing to tell apart. */
    public ErrorCode getCode() {
        return code;
    }
}
