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
] as const;

export type ErrorCode = (typeof ERROR_CODES)[number];

export function isErrorCode(value: unknown): value is ErrorCode {
    return typeof value === 'string' && (ERROR_CODES as readonly string[]).includes(value);
}
