package com.giuseppesica.maney.bankimport.model;

/**
 * A problem found while reading a file; {@code row} is the record number in the file. A row error ({@code warning}
 * null or false) means the row could not be staged; a warning (e.g. a rule that took too long) staged it anyway.
 */
public record RowError(long row, String message, Boolean warning) {

    public RowError(long row, String message) {
        this(row, message, null);
    }

    /** Not a bean getter, so JSON only carries {@code warning}. */
    public boolean warns() {
        return Boolean.TRUE.equals(warning);
    }
}
