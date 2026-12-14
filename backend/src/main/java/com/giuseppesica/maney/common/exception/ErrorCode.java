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
    /** Another account, category (among its siblings), tag or bank mapping of the user already has this name. */
    DUPLICATE_NAME,
    DUPLICATE_EMAIL,
    DUPLICATE_ISIN,
    REGISTRATION_CLOSED,
    /** Transactions use the account: it can only be archived. */
    ACCOUNT_IN_USE,
    /** The currency of an account with transactions cannot change. */
    ACCOUNT_CURRENCY_LOCKED,
    /** Another account of the user already has this IBAN; carries {@code accountId}. */
    IBAN_IN_USE,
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

    // Bank import (docs/phase-5-bank-import.md). Problems about one row carry rowNumber, about several rowNumbers.

    /** The uploaded body could not be read. */
    CSV_UNREADABLE,
    /** The file is not a valid CSV (e.g. an unclosed quote). */
    CSV_INVALID,
    CSV_EMPTY,
    /** Over 5 MB; carries {@code maxBytes}. */
    CSV_TOO_LARGE,
    /** Over 20,000 data rows; carries {@code maxRows}. */
    CSV_TOO_MANY_ROWS,
    /** The file is shorter than the mapping's header row; carries {@code headerRow}. */
    CSV_NO_HEADER_ROW,
    /** Columns the mapping names are not in the file's header; carries {@code columns}. */
    MAPPING_COLUMN_MISSING,
    /** The date format is not a valid pattern, or does not read a full date. */
    MAPPING_INVALID_DATE_PATTERN,
    /** A mapping needs either the amount column or the debit/credit columns, not both or neither. */
    MAPPING_AMOUNT_COLUMNS,
    /** An upload needs exactly one of mappingId and preset. */
    MAPPING_OR_PRESET_REQUIRED,
    /** The GENERIC preset has no columns: upload with a saved mapping. */
    GENERIC_NEEDS_MAPPING,
    /** The import is committed or discarded; carries {@code importStatus}. */
    IMPORT_NOT_OPEN,
    /** Rows still pending block the commit; carries {@code rowNumbers}. */
    IMPORT_PENDING_ROWS,
    /** Accepted rows reached the ledger since the upload; carries {@code rowNumbers}. */
    IMPORT_ROWS_ALREADY_IMPORTED,
    /** Accepted transfers whose other side is now in the ledger, saved as duplicates; carries {@code rowNumbers}. */
    TRANSFER_ALREADY_BOOKED,
    /** The kind is not EXPENSE, INCOME or TRANSFER; carries {@code rowNumber}. */
    ROW_KIND_NOT_ALLOWED,
    /** Money out marked as income, or money in as expense; carries {@code rowNumber}. */
    ROW_KIND_SIGN,
    /** An accepted row is not a valid transaction (a transfer without a valid other account); carries {@code rowNumber}. */
    ROW_INVALID,
    /** "Remember" on a row that is not an expense or income with a category; carries {@code rowNumber}. */
    ROW_REMEMBER_NEEDS_CATEGORY,
    /** "Remember" on a row whose text has no merchant name; carries {@code rowNumber}. */
    ROW_REMEMBER_NO_MERCHANT,
    /** Too many rows with "remember" in one batch; carries {@code maxRemembered}. */
    REMEMBER_LIMIT,
    /** A REGEX rule's pattern does not compile. */
    RULE_INVALID_REGEX,
    /** A REGEX rule uses back-references. */
    RULE_BACKREFERENCE,
    /** A rule's kind must be EXPENSE, INCOME or none. */
    RULE_INVALID_KIND,
    /** The same match, pattern and kind already exist. */
    RULE_DUPLICATE,
    /** Jev category suggestions are not set up on the server (no {@code MANEY_JEV_API_KEY}); docs/jev-suggestions.md. */
    ASSISTANT_NOT_CONFIGURED,
    /** Jev is already suggesting categories for this import (another tab or a repeated click). */
    SUGGESTION_RUNNING,

    // Statement adapters (docs/statement-adapters.md)
    /** No built-in format recognises the file (automatic detection): use a saved column mapping. */
    STATEMENT_FORMAT_UNKNOWN,
    /** The chosen format does not recognise the file; carries {@code format} and, when one does, {@code detectedFormat}. */
    STATEMENT_FORMAT_MISMATCH,
    /** A multi-account statement has no current account in the account's currency; carries {@code currencies}. */
    STATEMENT_NO_ACCOUNT_SECTION,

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

    // Portfolio analysis (docs/phase-7-analysis.md)
    /** An exposure key is not a known country or sector, or repeats in its list; carries dimension, index and key. */
    EXPOSURE_KEY,
    /** An exposure list adds up to more than 100% (beyond the rounding tolerance); carries dimension and total. */
    EXPOSURE_TOTAL,

    // Exposure read from the issuer's page (docs/exposure-sources.md)
    /** The link is not an English iShares, Vanguard UK or Invesco product page, nor a justETF profile. */
    EXPOSURE_SOURCE_URL,
    /** The linked page is about another fund; carries {@code pageIsin}. */
    EXPOSURE_ISIN_MISMATCH,
    /** Reading the issuer page failed (blocked, gone, no data, a label Maney cannot map...); HTTP 503. */
    EXPOSURE_FETCH,
    /** The weights are read from an issuer page: unlink it before typing them. */
    EXPOSURE_LINKED,
}
