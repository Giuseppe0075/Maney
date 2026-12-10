package com.giuseppesica.maney.ledger.model;

public enum TransactionKind {
    /** Money leaves one account. */
    EXPENSE,
    /** Money enters one account. */
    INCOME,
    /** Money moves between two of the user's accounts; never income or expense. */
    TRANSFER,
    /** Corrects one account's balance (opening balance, reconciliation); never income or expense. */
    ADJUSTMENT;

    /** Whether transactions of this kind can count as income/expense in reports. */
    public boolean canBeCounted() {
        return this == EXPENSE || this == INCOME;
    }
}
