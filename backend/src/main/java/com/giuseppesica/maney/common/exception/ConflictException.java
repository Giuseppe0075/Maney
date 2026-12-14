package com.giuseppesica.maney.common.exception;

import java.util.Map;

/** The request conflicts with existing data (HTTP 409), e.g. a duplicate email. */
public class ConflictException extends RuntimeException {

    private final ErrorCode code;
    private final Map<String, Object> properties;

    public ConflictException(String message) {
        this(null, message);
    }

    public ConflictException(ErrorCode code, String message) {
        this(code, message, Map.of());
    }

    /** {@code properties} are added to the problem next to {@code code}, e.g. {@code rowNumber}. */
    public ConflictException(ErrorCode code, String message, Map<String, Object> properties) {
        super(message);
        this.code = code;
        this.properties = Map.copyOf(properties);
    }

    /** The machine-readable reason, or null when the frontend has nothing to tell apart. */
    public ErrorCode getCode() {
        return code;
    }

    /** Extra machine-readable members of the problem (never null). */
    public Map<String, Object> getProperties() {
        return properties;
    }
}
