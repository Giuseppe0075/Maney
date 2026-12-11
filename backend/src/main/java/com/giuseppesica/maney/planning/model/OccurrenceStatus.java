package com.giuseppesica.maney.planning.model;

public enum OccurrenceStatus {
    /** The user confirmed it: a transaction was created. */
    CONFIRMED,
    /** The user skipped it: no transaction. */
    SKIPPED,
    /** Created automatically by a due call (auto_post templates). */
    AUTO_POSTED
}
