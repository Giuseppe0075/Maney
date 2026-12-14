package com.giuseppesica.maney.bankimport.model;

public enum BankImportStatus {
    /** Uploaded; rows are being reviewed and nothing is in the ledger yet. */
    REVIEW,
    /** Accepted rows are ledger transactions; the import is read-only. */
    COMMITTED,
    /** Thrown away before the commit (its rows are deleted). */
    DISCARDED
}
