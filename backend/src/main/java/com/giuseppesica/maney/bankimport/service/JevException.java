package com.giuseppesica.maney.bankimport.service;

/** A failed call to Jev; the message says why in English, for {@code SuggestResponse.problem}. */
public class JevException extends RuntimeException {

    public enum Kind {
        /** 401: the key is wrong or revoked. Stops the whole call. */
        UNAUTHORIZED,
        /**
         * OpenRouter will not serve any request like this one (no credits, spend limit, unknown model, too large).
         * Stops the whole call.
         */
        REFUSED,
        /** 429, still after one retry. */
        RATE_LIMITED,
        TIMEOUT,
        /** Any other failure, including an answer Maney cannot use. */
        ERROR;

        /** Asking about the other rows would fail the same way. */
        public boolean stopsTheCall() {
            return this == UNAUTHORIZED || this == REFUSED;
        }
    }

    private final Kind kind;

    public JevException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public JevException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
