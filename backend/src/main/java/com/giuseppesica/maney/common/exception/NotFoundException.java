package com.giuseppesica.maney.common.exception;

/**
 * Exception thrown when a requested resource is not found.
 * Maps to HTTP 404 Not Found.
 */
public class NotFoundException extends RuntimeException {

    private final ErrorCode code;

    public NotFoundException(String message) {
        this(null, message);
    }

    public NotFoundException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    /** The machine-readable reason, or null when the frontend has nothing to tell apart. */
    public ErrorCode getCode() {
        return code;
    }
}
