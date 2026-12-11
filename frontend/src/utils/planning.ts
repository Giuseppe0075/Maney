/**
 * Pure helpers of the Phase 6 planning screens (recurring, budgets, allocation), kept out of the components so they
 * can be unit-tested (planning.test.ts).
 */
import type { TFunction } from 'i18next';
import type { AssetClass } from '../types/investments';
import type { Transaction } from '../types/ledger';
import {
    ASSET_CLASS_KEYS,
    DAYS_OF_WEEK,
    type AllocationItem,
    type AutoPostedOccurrence,
    type BudgetProgressItem,
    type DayOfWeek,
    type RecurringKind,
    type RecurringTemplate,
    type RecurringTemplateRequest,
    type Schedule,
    type ScheduleType,
} from '../types/planning';
import { addDays, parseDecimal, type AppLocale, type Formatters } from './format';

// ---------------------------------------------------------------------------------------------------------------------
// Schedules

/** Days from 29 on fall back to the month's last day in shorter months (the backend clamps them). */
const LAST_SAFE_DAY = 28;

export type ScheduleDescriptor =
    | { key: 'monthly' | 'monthlyClamped'; day: number }
    | { key: 'everyNMonths' | 'everyNMonthsClamped'; day: number; count: number }
    | { key: 'weekly'; weekday: number }
    | { key: 'yearly'; month: number; day: number };

/** ISO weekday number: MONDAY = 1 … SUNDAY = 7. */
export const isoWeekday = (day: DayOfWeek) => DAYS_OF_WEEK.indexOf(day) + 1;

/**
 * What a schedule says, independent of the language; null when a field the type needs is missing. Every 1 month is
 * the same as monthly.
 */
export function scheduleDescriptor(s: Schedule): ScheduleDescriptor | null {
    switch (s.schedule) {
        case 'MONTHLY':
            if (s.dayOfMonth == null) return null;
            return { key: s.dayOfMonth > LAST_SAFE_DAY ? 'monthlyClamped' : 'monthly', day: s.dayOfMonth };
        case 'EVERY_N_MONTHS':
            if (s.dayOfMonth == null || s.intervalMonths == null) return null;
            if (s.intervalMonths === 1) {
                return { key: s.dayOfMonth > LAST_SAFE_DAY ? 'monthlyClamped' : 'monthly', day: s.dayOfMonth };
            }
            return {
                key: s.dayOfMonth > LAST_SAFE_DAY ? 'everyNMonthsClamped' : 'everyNMonths',
                day: s.dayOfMonth,
                count: s.intervalMonths,
            };
        case 'WEEKLY':
            return s.dayOfWeek == null ? null : { key: 'weekly', weekday: isoWeekday(s.dayOfWeek) };
        case 'YEARLY':
            return s.dayOfMonth == null || s.month == null ? null : { key: 'yearly', month: s.month, day: s.dayOfMonth };
    }
}

/** The schedule in words: "ogni mese il 27", "ogni 3 mesi il 5", "ogni lunedì", "ogni anno il 27 dicembre". */
export function describeSchedule(s: Schedule, t: TFunction, fmt: Formatters): string {
    const d = scheduleDescriptor(s);
    if (!d) return '';
    switch (d.key) {
        case 'monthly':
        case 'monthlyClamped':
            return t(`recurring.schedule.${d.key}`, { day: d.day });
        case 'everyNMonths':
        case 'everyNMonthsClamped':
            // `n`, not `count`: the text needs no plural forms (every 1 month is described as monthly).
            return t(`recurring.schedule.${d.key}`, { day: d.day, n: d.count });
        case 'weekly':
            return t('recurring.schedule.weekly', { weekday: fmt.weekday(d.weekday) });
        case 'yearly':
            return t('recurring.schedule.yearly', { date: fmt.dayMonth(d.month, d.day) });
    }
}

/** The weekday of an ISO date. */
export function dayOfWeekOf(iso: string): DayOfWeek {
    const jsDay = new Date(`${iso}T00:00:00`).getDay(); // 0 = Sunday
    return DAYS_OF_WEEK[(jsDay + 6) % 7];
}

/** A schedule of `type` that falls on `iso` (the day, weekday and month of that date; every 3 months by default). */
export function scheduleOn(type: ScheduleType, iso: string, intervalMonths = 3): Schedule {
    const day = Number(iso.slice(8, 10));
    const month = Number(iso.slice(5, 7));
    return {
        schedule: type,
        dayOfMonth: type === 'WEEKLY' ? null : day,
        dayOfWeek: type === 'WEEKLY' ? dayOfWeekOf(iso) : null,
        month: type === 'YEARLY' ? month : null,
        intervalMonths: type === 'EVERY_N_MONTHS' ? intervalMonths : null,
    };
}

/** Only the fields the schedule type uses (the API stores the others as null anyway). */
export function cleanSchedule(s: Schedule): Schedule {
    return {
        schedule: s.schedule,
        dayOfMonth: s.schedule === 'WEEKLY' ? null : s.dayOfMonth,
        dayOfWeek: s.schedule === 'WEEKLY' ? s.dayOfWeek : null,
        month: s.schedule === 'YEARLY' ? s.month : null,
        intervalMonths: s.schedule === 'EVERY_N_MONTHS' ? s.intervalMonths : null,
    };
}

// ---------------------------------------------------------------------------------------------------------------------
// Recurring templates

/** The request that saves a template unchanged (to flip one field, e.g. `active`). */
export function requestOf(template: RecurringTemplate): RecurringTemplateRequest {
    return {
        name: template.name,
        kind: template.kind,
        amount: template.amount,
        accountId: template.accountId,
        toAccountId: template.toAccountId,
        categoryId: template.categoryId,
        note: template.note,
        tags: template.tags,
        ...cleanSchedule(template),
        startOn: template.startOn,
        endOn: template.endOn,
        autoPost: template.autoPost,
        active: template.active,
    };
}

export const isRecurringKind = (kind: string): kind is RecurringKind =>
    kind === 'EXPENSE' || kind === 'INCOME' || kind === 'TRANSFER';

/**
 * "Rendi ricorrente": a monthly template on the transaction's day, with its kind, amount, accounts, category, note and
 * tags. It starts the day after the transaction, so the transaction itself is not proposed again as an occurrence.
 * Null for kinds a template can't have (adjustments, trades).
 */
export function templateFromTransaction(transaction: Transaction, name: string): RecurringTemplateRequest | null {
    if (!isRecurringKind(transaction.kind)) return null;
    const accountId = transaction.kind === 'INCOME' ? transaction.toAccountId : transaction.fromAccountId;
    if (accountId == null) return null;
    return {
        name: name.slice(0, 100),
        kind: transaction.kind,
        amount: transaction.amount,
        accountId,
        toAccountId: transaction.kind === 'TRANSFER' ? transaction.toAccountId : null,
        categoryId: transaction.kind === 'TRANSFER' ? null : transaction.categoryId,
        note: transaction.note,
        tags: transaction.tags,
        ...scheduleOn('MONTHLY', transaction.date),
        startOn: addDays(transaction.date, 1),
        endOn: null,
        autoPost: false,
        active: true,
    };
}

/** The amount as it affects the user's money: expenses negative, incomes positive, transfers null (no sign). */
export const signedRecurringAmount = (kind: RecurringKind, amount: number): number | null =>
    kind === 'EXPENSE' ? -amount : kind === 'INCOME' ? amount : null;

/**
 * Auto-posted occurrences gathered over several `GET /recurring/due` calls (each call returns only what it created),
 * without duplicates.
 */
export function mergeAutoPosted(seen: AutoPostedOccurrence[], fresh: AutoPostedOccurrence[]): AutoPostedOccurrence[] {
    const key = (o: AutoPostedOccurrence) => `${o.templateId}|${o.dueOn}`;
    const known = new Set(seen.map(key));
    const added = fresh.filter(o => !known.has(key(o)));
    return added.length === 0 ? seen : [...seen, ...added];
}

// ---------------------------------------------------------------------------------------------------------------------
// Budgets

export interface BudgetBarGeometry {
    /** Positions in percent of the bar's length (0–100). */
    spent: number;
    /** Where the budget ends; null when it is the end of the bar (nothing spent or projected beyond it). */
    limit: number | null;
    /** The projection's position; null when not shown. */
    projected: number | null;
}

/**
 * A budget bar: the scale reaches the largest of budget, spent and (when shown) projected, so an overspend or an
 * overshooting projection stays visible past the limit mark.
 */
export function budgetBar(item: Pick<BudgetProgressItem, 'budget' | 'spent' | 'projected'>, showProjected: boolean): BudgetBarGeometry {
    const spent = Math.max(0, item.spent);
    const budget = Math.max(0, item.budget);
    const projected = showProjected ? Math.max(0, item.projected) : 0;
    const scale = Math.max(budget, spent, projected);
    if (scale <= 0) return { spent: 0, limit: null, projected: showProjected ? 0 : null };
    const at = (value: number) => Math.round((value / scale) * 10000) / 100;
    return {
        spent: at(spent),
        limit: scale > budget ? at(budget) : null,
        projected: showProjected ? at(projected) : null,
    };
}

/** Whether a month's progress shows a projection: only the current month, once a day has passed and before its end. */
export const showsProjection = (elapsedDays: number, daysInMonth: number) => elapsedDays > 0 && elapsedDays < daysInMonth;

/** The `count` budgets closest to their limit (highest share spent first; budgets without a share last). */
export function closestToLimit(items: BudgetProgressItem[], count = 3): BudgetProgressItem[] {
    const share = (i: BudgetProgressItem) => i.pct ?? (i.spent > 0 ? Number.POSITIVE_INFINITY : -1);
    return [...items].sort((a, b) => share(b) - share(a)).slice(0, count);
}

// ---------------------------------------------------------------------------------------------------------------------
// Allocation

/** A line's name: the translated asset class, the instrument's name, or "deleted instrument". */
export function allocationLabel(item: Pick<AllocationItem, 'key' | 'name' | 'instrumentId'>, t: TFunction): string {
    if (item.instrumentId == null && !item.key.startsWith('instrument:')) {
        return isAssetClass(item.key) ? t(`assetClasses.${item.key}`) : item.key;
    }
    return item.name ?? t('allocation.unknownInstrument');
}

const isAssetClass = (key: string): key is AssetClass => (ASSET_CLASS_KEYS as readonly string[]).includes(key);

/** The dashboard's allocation card shows lines drifting more than this many points from their target. */
export const DRIFT_ALERT_POINTS = 5;

/** Lines beyond ±`threshold` points from their target, largest drift first. */
export function driftAlerts(items: AllocationItem[], threshold = DRIFT_ALERT_POINTS): AllocationItem[] {
    return items
        .filter(i => i.targetPct != null && i.driftPct != null && Math.abs(i.driftPct) > threshold)
        .sort((a, b) => Math.abs(b.driftPct ?? 0) - Math.abs(a.driftPct ?? 0));
}

/** Decimals the API accepts for a target percentage. */
export const TARGET_DECIMALS = 4;
/** How far the sum may be from 100 (the API's tolerance). */
export const TARGET_SUM_TOLERANCE = 0.01;

export interface TargetRow {
    key: string | null;
    /** As typed. */
    pct: string;
}

export type TargetRowError = 'key' | 'duplicate' | 'pct' | 'tooManyDecimals' | 'range';

export interface TargetValidation {
    /** One entry per row: why it can't be saved, or null. */
    rowErrors: (TargetRowError | null)[];
    /** Sum of the readable percentages, rounded to 4 decimals. */
    sum: number;
    /** 100 − sum. */
    missing: number;
    sumOk: boolean;
    /** The body's targets when everything is valid; null otherwise. An empty editor gives [] (clears the targets). */
    targets: { key: string; targetPct: number }[] | null;
}

/**
 * Checks the targets editor as the API will: a key per row, no duplicates, 0 < pct ≤ 100 with at most 4 decimals,
 * and a sum within 0.01 of 100. Rows left completely empty are ignored. The sum is added in ten-thousandths so 33,3333
 * × 3 doesn't drift.
 */
export function validateTargets(rows: TargetRow[], locale: AppLocale): TargetValidation {
    const seen = new Set<string>();
    let units = 0;
    const targets: { key: string; targetPct: number }[] = [];
    const rowErrors = rows.map((row): TargetRowError | null => {
        if (row.key == null && row.pct.trim() === '') return null;
        const parsed = parseDecimal(row.pct, locale, TARGET_DECIMALS);
        if (parsed.value != null && parsed.value > 0 && parsed.value <= 100) units += Math.round(parsed.value * 10000);
        if (row.key == null) return 'key';
        if (seen.has(row.key)) return 'duplicate';
        seen.add(row.key);
        if (parsed.error === 'tooManyDecimals') return 'tooManyDecimals';
        if (parsed.value == null) return 'pct';
        if (parsed.value <= 0 || parsed.value > 100) return 'range';
        targets.push({ key: row.key, targetPct: parsed.value });
        return null;
    });
    const sum = units / 10000;
    const empty = targets.length === 0 && rowErrors.every(e => e === null);
    const sumOk = empty || Math.abs(sum - 100) <= TARGET_SUM_TOLERANCE + 1e-9;
    const valid = rowErrors.every(e => e === null) && sumOk;
    return { rowErrors, sum, missing: Math.round((100 - sum) * 10000) / 10000, sumOk, targets: valid ? targets : null };
}
