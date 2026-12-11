package com.giuseppesica.maney.bankimport.model;

public enum RowStatus {
    /** Not reviewed yet: blocks the commit. */
    PENDING,
    /** Becomes a ledger transaction on commit. */
    ACCEPTED,
    /** Left out by the user. */
    SKIPPED,
    /** Already imported (or the other side of an imported transfer); left out unless the user accepts it. */
    DUPLICATE
}
