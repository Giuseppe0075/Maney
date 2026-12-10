package com.giuseppesica.maney.ledger.model;

public enum TransactionKind {
    /** Money leaves one account. */
    EXPENSE,
    /** Money enters one account. */
    INCOME,
    /** Money moves between two of the user's accounts; never income or expense. */
    TRANSFER,
    /** Corrects one account's balance (opening balance, reconciliation); never income or expense. */
    ADJUSTMENT,
    /** Cash paid for an investment (one posting out of the account); created only by the investments package. */
    BUY,
    /** Cash received from selling an investment (one posting into the account); created only by investments. */
    SELL;

    /** Trades are owned by the investments package and cannot be created or edited as plain transactions. */
    public boolean isTrade() {
        return this == BUY || this == SELL;
    }

    /** Whether transactions of this kind can count as income/expense in reports. */
    public boolean canBeCounted() {
        return this == EXPENSE || this == INCOME;
    }
}
