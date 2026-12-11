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

    // Planning (docs/phase-6-planning.md)
    /** A recurring template's kind is not EXPENSE, INCOME or TRANSFER. */
    RECURRING_KIND,
    /** {@code toAccountId} on a recurring expense or income. */
    RECURRING_TO_ACCOUNT,
    /** A recurring template's {@code endOn} is before its {@code startOn}. */
    RECURRING_END_BEFORE_START,
    /** The schedule type needs a field that is missing (e.g. MONTHLY without {@code dayOfMonth}). */
    SCHEDULE_INCOMPLETE,
    /** A YEARLY schedule on a day its month never has (e.g. 30 February). */
    SCHEDULE_INVALID_DAY,
    /** Confirm or skip on a paused template. */
    RECURRING_PAUSED,
    /** Confirming an occurrence that was skipped. */
    OCCURRENCE_SKIPPED,
    /** Skipping an occurrence that was already recorded (confirmed or auto-posted). */
    OCCURRENCE_RECORDED,
    /** Confirming an occurrence that fell while its template was paused. */
    OCCURRENCE_PAUSED,
    /** The occurrence is before the template's next due date and was never handled (dropped by a schedule change). */
    OCCURRENCE_NOT_DUE,
    /** Another budget of the same category (or another total budget) covers some of the months. */
    BUDGET_OVERLAP,
    /** Budgets go on top-level categories only. */
    BUDGET_SUBCATEGORY,
    /** A budget's {@code toMonth} is before its {@code fromMonth}. */
    BUDGET_MONTHS,
    /** A month parameter or field is not {@code yyyy-MM}. */
    INVALID_MONTH,
    /** Allocation targets do not sum to 100 (± 0.01). */
    TARGETS_SUM,
    /** Allocation targets mix asset classes and instruments. */
    TARGETS_MIXED_LEVELS,
    /** An allocation target key is neither an asset class nor {@code instrument:<id>}. */
    TARGETS_UNKNOWN_KEY,
    /** The same allocation target twice. */
    TARGETS_DUPLICATE,
    /** An allocation target names an instrument that is not in the catalog. */
    UNKNOWN_INSTRUMENT,
    /** The contribution amount of {@code /allocation} is not positive or has more than 2 decimals. */
    CONTRIBUTION_AMOUNT,
}
