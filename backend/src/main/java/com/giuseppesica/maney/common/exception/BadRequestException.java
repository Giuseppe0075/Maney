package com.giuseppesica.maney.common.exception;

import java.util.Map;

/** The request is well-formed but breaks a business rule (HTTP 400). */
public class BadRequestException extends RuntimeException {

    private final ErrorCode code;
    private final Map<String, Object> properties;

    public BadRequestException(String message) {
        this(null, message);
    }

    public BadRequestException(ErrorCode code, String message) {
        this(code, message, Map.of());
    }

    /** {@code properties} are added to the problem next to {@code code}, e.g. {@code rowNumber}. */
    public BadRequestException(ErrorCode code, String message, Map<String, Object> properties) {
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
