import type { AssetClass } from './investments';
import type { TransactionKind } from './ledger';

/**
 * Phase 6 planning (docs/phase-6-planning.md, backend `planning/dto`): recurring movements, budgets, allocation
 * targets. Money is EUR unless a `currency` says otherwise. Dates are ISO (yyyy-mm-dd), months yyyy-MM.
 *
 * Units differ on purpose: budget `pct` is a fraction (0.8 = 80%) like the Phase 4 reports, allocation percentages are
 * percent values with 2 decimals (12.34 = 12.34%) like the targets.
 */

/** The kinds a recurring template can have. */
export type RecurringKind = Extract<TransactionKind, 'EXPENSE' | 'INCOME' | 'TRANSFER'>;

export const RECURRING_KINDS: readonly RecurringKind[] = ['EXPENSE', 'INCOME', 'TRANSFER'];

export type ScheduleType = 'MONTHLY' | 'WEEKLY' | 'YEARLY' | 'EVERY_N_MONTHS';

export const SCHEDULE_TYPES: readonly ScheduleType[] = ['MONTHLY', 'WEEKLY', 'YEARLY', 'EVERY_N_MONTHS'];

export type DayOfWeek = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';

/** ISO order: Monday first (index 0). */
export const DAYS_OF_WEEK: readonly DayOfWeek[] = [
    'MONDAY',
    'TUESDAY',
    'WEDNESDAY',
    'THURSDAY',
    'FRIDAY',
    'SATURDAY',
    'SUNDAY',
];

/** The schedule fields of a template; which ones a type uses is in {@link RecurringTemplateRequest}. */
export interface Schedule {
    schedule: ScheduleType;
    dayOfMonth: number | null;
    dayOfWeek: DayOfWeek | null;
    /** 1–12. */
    month: number | null;
    /** 1–120, counted from the month of `startOn`. */
    intervalMonths: number | null;
}

/**
 * Body of `POST /recurring` and `PUT /recurring/{id}`. `accountId` is the source of expenses and transfers and the
 * destination of incomes; `toAccountId` only for transfers. MONTHLY uses `dayOfMonth`; WEEKLY `dayOfWeek`; YEARLY
 * `month` + `dayOfMonth`; EVERY_N_MONTHS `intervalMonths` + `dayOfMonth`. `autoPost`/`active` keep their value when null
 * (false/true on create).
 */
export interface RecurringTemplateRequest extends Schedule {
    name: string;
    kind: RecurringKind;
    amount: number;
    accountId: number;
    toAccountId: number | null;
    categoryId: number | null;
    note: string | null;
    tags: string[];
    startOn: string;
    endOn: string | null;
    autoPost: boolean | null;
    active: boolean | null;
}

export interface RecurringTemplate extends Schedule {
    id: number;
    name: string;
    kind: RecurringKind;
    amount: number;
    /** The account's currency. */
    currency: string;
    accountId: number;
    toAccountId: number | null;
    categoryId: number | null;
    note: string | null;
    tags: string[];
    startOn: string;
    endOn: string | null;
    /** Null when no occurrence is left before `endOn`. */
    nextDueOn: string | null;
    autoPost: boolean;
    active: boolean;
}

/** An occurrence `GET /recurring/due` created for an auto-post template (undo = delete the transaction). */
export interface AutoPostedOccurrence {
    templateId: number;
    name: string;
    dueOn: string;
    transactionId: number;
    kind: RecurringKind;
    amount: number;
    currency: string;
}

/** An occurrence waiting for confirm or skip. */
export interface DueOccurrence {
    templateId: number;
    name: string;
    kind: RecurringKind;
    dueOn: string;
    amount: number;
    currency: string;
    accountId: number;
    toAccountId: number | null;
    categoryId: number | null;
    note: string | null;
    tags: string[];
    autoPost: boolean;
    /** Set (English) when an auto-post template could not be posted, e.g. its accounts no longer fit the kind. */
    problem: string | null;
}

/** `GET /recurring/due`: `autoPosted` lists only what this call created. */
export interface DueResponse {
    /** Today (Europe/Rome). */
    date: string;
    autoPosted: AutoPostedOccurrence[];
    /** Oldest first. */
    due: DueOccurrence[];
}

/** Overrides for `POST /recurring/due/{templateId}/{date}/confirm`; every field defaults to the template's. */
export interface ConfirmRequest {
    amount?: number | null;
    date?: string | null;
    accountId?: number | null;
    note?: string | null;
}

export type OccurrenceStatus = 'CONFIRMED' | 'SKIPPED' | 'AUTO_POSTED' | 'PAUSED';

export interface OccurrenceResponse {
    templateId: number;
    dueOn: string;
    status: OccurrenceStatus;
    /** Null when skipped or when the transaction was deleted. */
    transactionId: number | null;
    nextDueOn: string | null;
}

/** Body of `POST /budgets` and `PUT /budgets/{id}`; `categoryId` null is the total of all expenses. */
export interface BudgetRequest {
    categoryId: number | null;
    amount: number;
    fromMonth: string;
    toMonth: string | null;
    rollover: boolean | null;
}

export interface Budget {
    id: number;
    categoryId: number | null;
    categoryName: string | null;
    categoryEmoji: string | null;
    amount: number;
    currency: string;
    fromMonth: string;
    toMonth: string | null;
    rollover: boolean;
}

export type BudgetStatus = 'OK' | 'WARNING' | 'OVER';

export interface BudgetProgressItem {
    budgetId: number;
    /** Null for the total budget. */
    categoryId: number | null;
    name: string | null;
    emoji: string | null;
    /** The monthly amount. */
    amount: number;
    /** What rollover adds (negative after an overspent month; 0 without rollover). */
    carriedOver: number;
    /** amount + carriedOver. */
    budget: number;
    spent: number;
    remaining: number;
    /** spent / budget as a fraction with 4 decimals; null when the budget is not positive. */
    pct: number | null;
    /** spent / elapsed days × days in month for the current month; = spent otherwise. */
    projected: number;
    status: BudgetStatus;
}

/** `GET /budgets/progress?month=`. */
export interface BudgetProgress {
    month: string;
    currency: string;
    daysInMonth: number;
    /** All days for a past month, today's day for the current one, 0 for a future one. */
    elapsedDays: number;
    /** The total budget first, then by name. */
    budgets: BudgetProgressItem[];
}

export type AllocationLevel = 'ASSET_CLASS' | 'INSTRUMENT';

export interface AllocationTarget {
    /** An asset class or `instrument:<id>`. */
    key: string;
    instrumentId: number | null;
    /** The instrument's name; null for classes and for instruments deleted from the catalog. */
    name: string | null;
    /** Percent value (25 = 25%). */
    targetPct: number;
}

/** `GET /allocation/targets`; `level` null without targets. */
export interface AllocationTargets {
    level: AllocationLevel | null;
    targets: AllocationTarget[];
    liquidityTarget: number | null;
}

/** `PUT /allocation/targets` replaces the whole set; an empty list clears it. */
export interface AllocationTargetsRequest {
    targets: { key: string; targetPct: number }[];
    liquidityTarget: number | null;
}

export interface AllocationItem {
    key: string;
    instrumentId: number | null;
    name: string | null;
    /** A position of this line has no price: `currentPct`, `driftPct` and `driftAmount` are null. */
    missingPrice: boolean;
    value: number;
    currentPct: number | null;
    /** 0 for what is held without a target; null when there are no targets at all. */
    targetPct: number | null;
    /** currentPct − targetPct, in points. */
    driftPct: number | null;
    driftAmount: number | null;
    contribution: number | null;
    afterPct: number | null;
    /** + buy, − sell. */
    rebalanceAmount: number | null;
    rebalanceTax: number | null;
}

/** `GET /allocation?amount=`. While `missingPrices` > 0 the advice fields are all null. */
export interface Allocation {
    currency: string;
    refreshing: boolean;
    level: AllocationLevel;
    invested: number;
    missingPrices: number;
    liquidity: { current: number | null; target: number | null; available: number | null };
    contributionAmount: number | null;
    items: AllocationItem[];
    rebalancing: { buys: number; sells: number; estimatedTax: number } | null;
}

export const ASSET_CLASS_KEYS: readonly AssetClass[] = ['EQUITY', 'BOND', 'COMMODITY', 'MONEY_MARKET', 'OTHER'];

/** What the user assumes in the net worth projection, in euro. */
export interface ProjectionPlan {
    /** Set aside each month; null: the usual amount, from the data. */
    monthly: number | null;
    /** Assumed yearly growth of the invested part and of what is added, in percent. */
    rate: number;
    years: number;
    /** An amount to reach; null for none. */
    goal: number | null;
}
