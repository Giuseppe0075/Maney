/**
 * Machine-readable reasons the API puts in a problem's `code` (backend `common/exception/ErrorCode`, table in
 * docs/phase-2-frontend.md). Codes are never renamed, but new ones may appear: anything not listed here is treated as
 * no code, and the problem's `detail` is shown instead.
 */
export const ERROR_CODES = [
    'VALIDATION',
    'DATA_CONFLICT',
    'DUPLICATE_NAME',
    'DUPLICATE_EMAIL',
    'DUPLICATE_ISIN',
    'REGISTRATION_CLOSED',
    'ACCOUNT_IN_USE',
    'ACCOUNT_CURRENCY_LOCKED',
    'CATEGORY_IN_USE',
    'CATEGORY_HAS_SUBCATEGORIES',
    'TRADE_TRANSACTION',
    'TRADE_KIND',
    'OVERSELL',
    'FUTURE_TRADE',
    'TRADE_CURRENCY',
    'TAXES_ON_BUY',
    'COSTS_EXCEED_AMOUNT',
    'INSTRUMENT_IN_USE',
    'CSV_UNREADABLE',
    'CSV_INVALID',
    'CSV_EMPTY',
    'CSV_TOO_LARGE',
    'CSV_TOO_MANY_ROWS',
    'CSV_NO_HEADER_ROW',
    'MAPPING_COLUMN_MISSING',
    'MAPPING_INVALID_DATE_PATTERN',
    'MAPPING_AMOUNT_COLUMNS',
    'MAPPING_OR_PRESET_REQUIRED',
    'GENERIC_NEEDS_MAPPING',
    'IMPORT_NOT_OPEN',
    'IMPORT_PENDING_ROWS',
    'IMPORT_ROWS_ALREADY_IMPORTED',
    'TRANSFER_ALREADY_BOOKED',
    'ROW_KIND_NOT_ALLOWED',
    'ROW_KIND_SIGN',
    'ROW_INVALID',
    'ROW_REMEMBER_NEEDS_CATEGORY',
    'ROW_REMEMBER_NO_MERCHANT',
    'REMEMBER_LIMIT',
    'RULE_INVALID_REGEX',
    'RULE_BACKREFERENCE',
    'RULE_INVALID_KIND',
    'RULE_DUPLICATE',
] as const;

export type ErrorCode = (typeof ERROR_CODES)[number];

export function isErrorCode(value: unknown): value is ErrorCode {
    return typeof value === 'string' && (ERROR_CODES as readonly string[]).includes(value);
}
