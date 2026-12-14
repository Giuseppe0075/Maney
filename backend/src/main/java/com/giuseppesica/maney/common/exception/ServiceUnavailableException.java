package com.giuseppesica.maney.common.exception;

/** An external service Maney depends on (e.g. the price provider) cannot be reached right now (HTTP 503). */
public class ServiceUnavailableException extends RuntimeException {

    private final ErrorCode code;

    public ServiceUnavailableException(String message) {
        this(null, message);
    }

    public ServiceUnavailableException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    /** The machine-readable reason, or null when the frontend has nothing to tell apart. */
    public ErrorCode getCode() {
        return code;
    }
}
