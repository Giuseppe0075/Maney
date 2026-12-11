/**
 * Pure helpers of the Phase 6 planning screens (recurring, budgets, allocation), kept out of the components so they
 * can be unit-tested (planning.test.ts).
 */
import type { TFunction } from 'i18next';
import type { ErrorCode } from '../types/errors';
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
import { PERCENT_DECIMALS, addDays, parseDecimal, type AppLocale, type Formatters } from './format';

// ---------------------------------------------------------------------------------------------------------------------
// Schedules

/** Days from 29 on fall back to the month's last day in shorter months (the backend clamps them). */
const LAST_SAFE_DAY = 28;

export type ScheduleDescriptor =
    | { key: 'monthly' | 'monthlyClamped'; day: number }
    | { key: 'everyNMonths' | 'everyNMonthsClamped'; day: number; count: number }
    | { key: 'weekly'; weekday: number }
    | { key: 'yearly' | 'yearlyClamped'; month: number; day: number };

/** The longest each month gets (February 29, in leap years). */
const MAX_MONTH_DAYS = [31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];

/** The last day `month` (1–12) can have: 29 for February. */
export const maxDayOfMonth = (month: number) => MAX_MONTH_DAYS[month - 1] ?? 31;

/** Whether a yearly date exists (30 February, 31 April don't; 29 February does, in leap years). */
export const isValidYearlyDay = (month: number, day: number) =>
    Number.isInteger(month) && month >= 1 && month <= 12 && Number.isInteger(day) && day >= 1 && day <= maxDayOfMonth(month);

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
            if (s.dayOfMonth == null || s.month == null || !isValidYearlyDay(s.month, s.dayOfMonth)) return null;
            // 29 February falls on the 28th in common years (the backend clamps it).
            return { key: s.month === 2 && s.dayOfMonth === 29 ? 'yearlyClamped' : 'yearly', month: s.month, day: s.dayOfMonth };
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
        case 'yearlyClamped':
            return t(`recurring.schedule.${d.key}`, { date: fmt.dayMonth(d.month, d.day) });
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

// Dates as ISO strings and months as indexes (year × 12 + month − 1), so nothing depends on the time zone.
const pad2 = (n: number) => String(n).padStart(2, '0');
const monthIndex = (iso: string) => Number(iso.slice(0, 4)) * 12 + Number(iso.slice(5, 7)) - 1;
const daysInMonth = (index: number) => new Date(Date.UTC(Math.floor(index / 12), (index % 12) + 1, 0)).getUTCDate();
/** Day `day` of the month at `index`, or its last day when the month is shorter. */
const clampedDay = (index: number, day: number) =>
    `${Math.floor(index / 12)}-${pad2((index % 12) + 1)}-${pad2(Math.min(day, daysInMonth(index)))}`;

/**
 * The first date of the schedule on or after `date` (and on or after `startOn`); null past `endOn` or when the
 * schedule is incomplete. Mirrors the backend's `Schedule.firstOnOrAfter`: days past a month's end fall on its last
 * day, and every N months counts from the month of `startOn`.
 */
export function firstOnOrAfter(s: Schedule, startOn: string, endOn: string | null, date: string): string | null {
    const base = date < startOn ? startOn : date;
    const baseMonth = monthIndex(base);
    let candidate: string;
    switch (s.schedule) {
        case 'MONTHLY': {
            if (s.dayOfMonth == null) return null;
            const d = clampedDay(baseMonth, s.dayOfMonth);
            candidate = d < base ? clampedDay(baseMonth + 1, s.dayOfMonth) : d;
            break;
        }
        case 'WEEKLY': {
            if (s.dayOfWeek == null) return null;
            candidate = addDays(base, (isoWeekday(s.dayOfWeek) - isoWeekday(dayOfWeekOf(base)) + 7) % 7);
            break;
        }
        case 'YEARLY': {
            if (s.month == null || s.dayOfMonth == null || !isValidYearlyDay(s.month, s.dayOfMonth)) return null;
            const index = Number(base.slice(0, 4)) * 12 + s.month - 1;
            const d = clampedDay(index, s.dayOfMonth);
            candidate = d < base ? clampedDay(index + 12, s.dayOfMonth) : d;
            break;
        }
        case 'EVERY_N_MONTHS': {
            const n = s.intervalMonths;
            if (s.dayOfMonth == null || n == null || n < 1) return null;
            const anchor = monthIndex(startOn);
            const k = Math.ceil((baseMonth - anchor) / n);
            const d = clampedDay(anchor + k * n, s.dayOfMonth);
            candidate = d < base ? clampedDay(anchor + (k + 1) * n, s.dayOfMonth) : d;
            break;
        }
    }
    return endOn != null && candidate > endOn ? null : candidate;
}

/** At most this many occurrences are counted (the backend lists at most 500 per template in one due call). */
export const OCCURRENCE_COUNT_CAP = 500;

/** How many dates of the schedule fall from `startOn` to `through`, both included (capped). */
export function countOccurrences(s: Schedule, startOn: string, endOn: string | null, through: string): number {
    let count = 0;
    for (
        let next = firstOnOrAfter(s, startOn, endOn, startOn);
        next != null && next <= through && count < OCCURRENCE_COUNT_CAP;
        next = firstOnOrAfter(s, startOn, endOn, addDays(next, 1))
    ) {
        count++;
    }
    return count;
}

/**
 * Where a template made from a transaction starts: its first date after today (and after the transaction), so the
 * dates already passed, likely entered by hand, are not proposed again. `from` is the transaction's date, which the
 * schedule falls on (every N months counts from its month).
 */
export function defaultStartOn(s: Schedule, from: string, todayIso: string): string | null {
    const after = from > todayIso ? from : todayIso;
    return firstOnOrAfter(s, from, null, addDays(after, 1));
}

/** `iso` moved back by `months`, on the same day or the month's last. */
const monthsBefore = (iso: string, months: number) => clampedDay(monthIndex(iso) - months, Number(iso.slice(8, 10)));

/**
 * The past dates a new template would propose (counted through today, as the due list does) when it starts more than
 * one period ago; 0 otherwise, or when the schedule is incomplete.
 */
export function pastDatesToPropose(s: Schedule, startOn: string, endOn: string | null, todayIso: string): number {
    let limit: string | null;
    switch (s.schedule) {
        case 'WEEKLY':
            limit = addDays(todayIso, -7);
            break;
        case 'MONTHLY':
            limit = monthsBefore(todayIso, 1);
            break;
        case 'EVERY_N_MONTHS':
            limit = s.intervalMonths != null && s.intervalMonths >= 1 ? monthsBefore(todayIso, s.intervalMonths) : null;
            break;
        case 'YEARLY':
            limit = monthsBefore(todayIso, 12);
            break;
    }
    if (limit == null || startOn >= limit) return 0;
    return countOccurrences(s, startOn, endOn, todayIso);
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
 * tags. It starts on its first date after today ({@link defaultStartOn}), so neither the transaction nor the dates
 * since, likely entered by hand, are proposed again. Null for kinds a template can't have (adjustments, trades).
 */
export function templateFromTransaction(
    transaction: Pick<Transaction, 'kind' | 'amount' | 'fromAccountId' | 'toAccountId' | 'categoryId' | 'note' | 'tags' | 'date'>,
    name: string,
    todayIso: string,
): RecurringTemplateRequest | null {
    if (!isRecurringKind(transaction.kind)) return null;
    const accountId = transaction.kind === 'INCOME' ? transaction.toAccountId : transaction.fromAccountId;
    if (accountId == null) return null;
    const schedule = scheduleOn('MONTHLY', transaction.date);
    return {
        name: name.slice(0, 100),
        kind: transaction.kind,
        amount: transaction.amount,
        accountId,
        toAccountId: transaction.kind === 'TRANSFER' ? transaction.toAccountId : null,
        categoryId: transaction.kind === 'TRANSFER' ? null : transaction.categoryId,
        note: transaction.note,
        tags: transaction.tags,
        ...schedule,
        startOn: defaultStartOn(schedule, transaction.date, todayIso) ?? addDays(transaction.date, 1),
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

/**
 * The 409 codes meaning a due occurrence was already handled, or can no longer be (elsewhere: another tab, the
 * recurring page): editing it further is pointless, so the edit dialog closes and the due list reloads.
 */
const STALE_OCCURRENCE_CODES: ReadonlySet<ErrorCode> = new Set([
    'OCCURRENCE_RECORDED',
    'OCCURRENCE_SKIPPED',
    'OCCURRENCE_PAUSED',
    'OCCURRENCE_NOT_DUE',
    'RECURRING_PAUSED',
]);

export const isStaleOccurrence = (code: ErrorCode | null): boolean => code != null && STALE_OCCURRENCE_CODES.has(code);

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

/**
 * Decimals of a target percentage. The API accepts 4 but answers with 2, so more would come back rounded and the
 * reopened editor would show a sum other than 100.
 */
export const TARGET_DECIMALS = PERCENT_DECIMALS;
/** How far the sum may be from 100 (the API's tolerance). */
export const TARGET_SUM_TOLERANCE = 0.01;

export interface TargetRow {
    key: string | null;
    /** As typed. */
    pct: string;
}

export type TargetRowError = 'key' | 'duplicate' | 'pctRequired' | 'pct' | 'tooManyDecimals' | 'range';

export interface TargetValidation {
    /** One entry per row: why it can't be saved, or null. */
    rowErrors: (TargetRowError | null)[];
    /** Sum of the readable percentages, rounded to 2 decimals. */
    sum: number;
    /** 100 − sum. */
    missing: number;
    sumOk: boolean;
    /** The body's targets when everything is valid; null otherwise. An empty editor gives [] (clears the targets). */
    targets: { key: string; targetPct: number }[] | null;
}

/**
 * Checks the targets editor as the API will: a key per row, no duplicates, 0 < pct ≤ 100 with at most 2 decimals,
 * and a sum within 0.01 of 100. Rows left completely empty are ignored. The sum is added in hundredths, so it never
 * drifts.
 */
export function validateTargets(rows: TargetRow[], locale: AppLocale): TargetValidation {
    const seen = new Set<string>();
    let units = 0;
    const targets: { key: string; targetPct: number }[] = [];
    const rowErrors = rows.map((row): TargetRowError | null => {
        if (row.key == null && row.pct.trim() === '') return null;
        const parsed = parseDecimal(row.pct, locale, TARGET_DECIMALS);
        if (parsed.value != null && parsed.value > 0 && parsed.value <= 100) units += Math.round(parsed.value * 100);
        if (row.key == null) return 'key';
        if (seen.has(row.key)) return 'duplicate';
        seen.add(row.key);
        if (parsed.error === 'tooManyDecimals') return 'tooManyDecimals';
        if (parsed.value == null) return row.pct.trim() === '' ? 'pctRequired' : 'pct';
        if (parsed.value <= 0 || parsed.value > 100) return 'range';
        targets.push({ key: row.key, targetPct: parsed.value });
        return null;
    });
    const sum = units / 100;
    const empty = targets.length === 0 && rowErrors.every(e => e === null);
    const sumOk = empty || Math.abs(sum - 100) <= TARGET_SUM_TOLERANCE + 1e-9;
    const valid = rowErrors.every(e => e === null) && sumOk;
    return { rowErrors, sum, missing: Math.round((100 - sum) * 100) / 100, sumOk, targets: valid ? targets : null };
}

/** Why the targets editor can't be saved yet: a row to fix, a sum other than 100, or nothing chosen. */
export type TargetsBlocker = 'rows' | 'sum' | 'empty';

/**
 * Null when the targets editor can be saved. Saving no targets clears them, which takes "remove all" (no rows left)
 * when there are targets to lose: blank rows, e.g. right after a level change, don't clear them.
 */
export function targetsBlocker(validation: TargetValidation, rowCount: number, hadTargets: boolean): TargetsBlocker | null {
    if (validation.rowErrors.some(e => e !== null)) return 'rows';
    if (!validation.sumOk || validation.targets == null) return 'sum';
    if (validation.targets.length === 0 && rowCount > 0 && hadTargets) return 'empty';
    return null;
}
