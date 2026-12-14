package com.giuseppesica.maney.common.exception;

/**
 * Exception thrown when a user tries to access a resource they don't have permission for.
 * Maps to HTTP 403 Forbidden.
 */
public class ForbiddenException extends RuntimeException {

    private final ErrorCode code;

    public ForbiddenException(String message) {
        this(null, message);
    }

    public ForbiddenException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    /** The machine-readable reason, or null when the frontend has nothing to tell apart. */
    public ErrorCode getCode() {
        return code;
    }
}
