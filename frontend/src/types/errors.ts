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
    'RECURRING_KIND',
    'RECURRING_TO_ACCOUNT',
    'RECURRING_END_BEFORE_START',
    'SCHEDULE_INCOMPLETE',
    'SCHEDULE_INVALID_DAY',
    'RECURRING_PAUSED',
    'OCCURRENCE_SKIPPED',
    'OCCURRENCE_RECORDED',
    'OCCURRENCE_PAUSED',
    'OCCURRENCE_NOT_DUE',
    'BUDGET_OVERLAP',
    'BUDGET_SUBCATEGORY',
    'BUDGET_MONTHS',
    'INVALID_MONTH',
    'TARGETS_SUM',
    'TARGETS_MIXED_LEVELS',
    'TARGETS_UNKNOWN_KEY',
    'TARGETS_DUPLICATE',
    'UNKNOWN_INSTRUMENT',
    'CONTRIBUTION_AMOUNT',
] as const;

export type ErrorCode = (typeof ERROR_CODES)[number];

export function isErrorCode(value: unknown): value is ErrorCode {
    return typeof value === 'string' && (ERROR_CODES as readonly string[]).includes(value);
}
