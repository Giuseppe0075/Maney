package com.giuseppesica.maney.common.exception;

/**
 * Machine-readable reasons for a problem response, sent as its {@code code} property so the frontend can show its
 * own translated message instead of the English {@code detail}. The names are part of the API: never rename one.
 * The table of codes is in docs/phase-2-frontend.md.
 */
public enum ErrorCode {
    /** Bean Validation failed; the problem also carries {@code fieldErrors}. */
    VALIDATION,
    /** A database constraint failed (a race the service checks did not catch). */
    DATA_CONFLICT,
    /** Another account, category (among its siblings) or tag of the user already has this name. */
    DUPLICATE_NAME,
    DUPLICATE_EMAIL,
    DUPLICATE_ISIN,
    REGISTRATION_CLOSED,
    /** Transactions use the account: it can only be archived. */
    ACCOUNT_IN_USE,
    /** The currency of an account with transactions cannot change. */
    ACCOUNT_CURRENCY_LOCKED,
    /** Transactions use the category. */
    CATEGORY_IN_USE,
    /** The category has subcategories, so it cannot be deleted or become a subcategory. */
    CATEGORY_HAS_SUBCATEGORIES,
    /** The transaction belongs to a trade: it changes only through {@code /api/trades}. */
    TRADE_TRANSACTION,
    /** BUY/SELL cannot be created as plain transactions. */
    TRADE_KIND,
    /** A sell would exceed the quantity held at its date. */
    OVERSELL,
    FUTURE_TRADE,
    /** Trades need a EUR cash account for now. */
    TRADE_CURRENCY,
    /** Taxes are only withheld on sells. */
    TAXES_ON_BUY,
    /** Fees and taxes exceed the amount of the sell. */
    COSTS_EXCEED_AMOUNT,
    INSTRUMENT_IN_USE,
}
