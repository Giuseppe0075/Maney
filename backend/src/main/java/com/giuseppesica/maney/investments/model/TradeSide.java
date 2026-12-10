package com.giuseppesica.maney.investments.model;

import com.giuseppesica.maney.ledger.model.TransactionKind;

public enum TradeSide {
    BUY,
    SELL;

    /** The kind of the ledger transaction that records the cash side of the trade. */
    public TransactionKind transactionKind() {
        return this == BUY ? TransactionKind.BUY : TransactionKind.SELL;
    }
}
