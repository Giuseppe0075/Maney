package com.giuseppesica.maney.common.exception;

/** The request conflicts with existing data (HTTP 409), e.g. a duplicate email. */
public class ConflictException extends RuntimeException {

    private final ErrorCode code;

    public ConflictException(String message) {
        this(null, message);
    }

    public ConflictException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    /** The machine-readable reason, or null when the frontend has nothing to tell apart. */
    public ErrorCode getCode() {
        return code;
    }
}
