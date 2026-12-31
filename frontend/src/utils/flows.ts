/**
 * Pure figures of the "Entrate e uscite" page: the cash flow of a month or a year, each category against its usual
 * level, and the fixed costs recognised among the movements.
 */
import type { Transaction } from '../types/ledger';
import type { CashFlow, CashFlowCategory } from '../types/reports';
import { addDays, addMonths, monthOf } from './format';

/** A month (yyyy-MM) or a year (yyyy). */
export type Period = string;

export const isYear = (period: Period) => period.length === 4;
export const isPeriod = (text: string | null): text is Period => text != null && /^\d{4}(-(0[1-9]|1[0-2]))?$/.test(text);

export const periodRange = (period: Period): { from: string; to: string } => {
    if (isYear(period)) return { from: `${period}-01-01`, to: `${period}-12-31` };
    return { from: `${period}-01`, to: addDays(`${addMonths(period, 1)}-01`, -1) };
};

export const shiftPeriod = (period: Period, by: number): Period => (isYear(period) ? String(Number(period) + by) : addMonths(period, by));

/** From a year to one of its months (the current one, or December) and back; a period of that kind already stays. */
export function periodAs(kind: 'year' | 'month', period: Period, currentMonth: string): Period {
    if (kind === 'year') return period.slice(0, 4);
    if (!isYear(period)) return period;
    return currentMonth.startsWith(period) ? currentMonth : `${period}-12`;
}

/** Indexes of the period's months in the cash flow. */
export const periodIndexes = (cash: CashFlow, period: Period): number[] =>
    cash.months.flatMap((month, i) => (month.startsWith(period) ? [i] : []));

const sumAt = (list: readonly number[], indexes: readonly number[]) => indexes.reduce((sum, i) => sum + list[i], 0);

export interface FlowItem {
    /** The category's id; null groups what has none. */
    id: number | null;
    name: string | null;
    emoji: string | null;
    /** Always positive: how much came in or went out. */
    amount: number;
    /** The same for the comparison period, at the same scale; null when there is nothing to compare with. */
    usual: number | null;
    category: CashFlowCategory;
}

export interface FlowSummary {
    income: number;
    /** Positive. */
    expense: number;
    saved: number;
    /** saved / income; null without income. */
    rate: number | null;
    /** Largest first. */
    sources: FlowItem[];
    destinations: FlowItem[];
    /** What `usual` is: the average of this many months before, or the same months of the year before (0: nothing). */
    comparedMonths: number;
}

/**
 * The indexes a period is compared with: for a month, up to 12 months before it (averaged); for a year, the same
 * months of the year before, so a year in progress is not compared with a whole one.
 */
function comparison(cash: CashFlow, period: Period): { indexes: number[]; divisor: number } {
    if (!isYear(period)) {
        const indexes = cash.months.flatMap((month, i) => (month < period && month >= addMonths(period, -12) ? [i] : []));
        return { indexes, divisor: indexes.length };
    }
    const now = periodIndexes(cash, period);
    const indexes = now.map(i => cash.months.indexOf(addMonths(cash.months[i], -12)));
    return indexes.length > 0 && indexes.every(i => i >= 0) ? { indexes, divisor: 1 } : { indexes: [], divisor: 0 };
}

/** The period's flow. A category with both income and expenses is on both sides, each with its own amount. */
export function summarize(cash: CashFlow, period: Period): FlowSummary {
    const indexes = periodIndexes(cash, period);
    const versus = comparison(cash, period);
    const income = sumAt(cash.totals.income, indexes);
    const expense = -sumAt(cash.totals.expense, indexes);
    const sources: FlowItem[] = [];
    const destinations: FlowItem[] = [];
    for (const category of cash.categories) {
        const total = sumAt(category.amounts, indexes);
        const before = versus.divisor > 0 ? sumAt(category.amounts, versus.indexes) / versus.divisor : null;
        if (total === 0) continue;
        const sign = category.kind === 'INCOME' ? 1 : -1;
        (category.kind === 'INCOME' ? sources : destinations).push({
            id: category.categoryId,
            name: category.name,
            emoji: category.emoji,
            amount: total * sign,
            usual: before == null ? null : Math.max(0, before * sign),
            category,
        });
    }
    const largestFirst = (a: FlowItem, b: FlowItem) => b.amount - a.amount;
    return {
        income,
        expense,
        saved: income - expense,
        rate: income > 0 ? (income - expense) / income : null,
        sources: sources.sort(largestFirst),
        destinations: destinations.sort(largestFirst),
        comparedMonths: versus.indexes.length,
    };
}

/** What a category costs in a month, averaged over up to twelve months before `now` (yyyy-MM); 0 for an income. */
export function usualExpense(amounts: readonly number[], months: readonly string[], now: string): number {
    const before = months.flatMap((month, i) => (month < now && month >= addMonths(now, -12) ? [i] : []));
    return before.length > 0 ? Math.max(0, -sumAt(amounts, before) / before.length) : 0;
}

export interface FixedCost {
    /** The note the payments share. */
    note: string;
    categoryId: number | null;
    accountId: number | null;
    /** The latest payment. */
    amount: number;
    /** The average over the payments found. */
    average: number;
    /** Every payment was the same amount. */
    steady: boolean;
    lastOn: string;
    /** One month after the last payment: a guess, not a due date. */
    nextOn: string;
    payments: number;
    last: Transaction;
}

/** Payments between these many days apart look monthly (a due date moves around weekends). */
const MONTHLY_GAP = { min: 25, max: 36 };
const MIN_PAYMENTS = 3;
/** How far a payment may be from the average and still be the same one. */
const MAX_SPREAD = 0.6;
/** A bill costs what it cost the month before; its price may change once. Fuel or groceries cost something else each time. */
const SAME_PRICE = 0.1;
const MAX_PRICE_CHANGES = 1;

/**
 * Expenses that repeat every month: the same note, at least three times in a row about a month apart, at the same
 * price (it may have changed once), and still going on (the last one no older than a month and a half). Largest first.
 */
export function fixedCosts(transactions: readonly Transaction[], todayIso: string): FixedCost[] {
    const groups = new Map<string, Transaction[]>();
    for (const tx of transactions) {
        const note = tx.note?.trim();
        if (tx.kind !== 'EXPENSE' || !tx.counted || tx.currency !== 'EUR' || !note) continue;
        const key = note.toLowerCase();
        groups.set(key, [...(groups.get(key) ?? []), tx]);
    }
    const found: FixedCost[] = [];
    for (const group of groups.values()) {
        const list = [...group].sort((a, b) => a.date.localeCompare(b.date));
        const last = list[list.length - 1];
        if (list.length < MIN_PAYMENTS || last.date < addDays(todayIso, -45)) continue;
        const gaps = list.slice(1).map((tx, i) => (Date.parse(tx.date) - Date.parse(list[i].date)) / 86_400_000);
        if (!gaps.every(gap => gap >= MONTHLY_GAP.min && gap <= MONTHLY_GAP.max)) continue;
        const average = list.reduce((sum, tx) => sum + tx.amount, 0) / list.length;
        if (list.some(tx => Math.abs(tx.amount - average) > average * MAX_SPREAD)) continue;
        const changes = list.slice(1).filter((tx, i) => Math.abs(tx.amount - list[i].amount) > list[i].amount * SAME_PRICE);
        if (changes.length > MAX_PRICE_CHANGES) continue;
        const day = last.date.slice(8, 10);
        const nextMonth = addMonths(monthOf(last.date), 1);
        const nextEnd = periodRange(nextMonth).to;
        const next = `${nextMonth}-${day}`;
        found.push({
            note: last.note?.trim() ?? '',
            categoryId: last.categoryId,
            accountId: last.fromAccountId,
            amount: last.amount,
            average,
            steady: list.every(tx => tx.amount === last.amount),
            lastOn: last.date,
            nextOn: next > nextEnd ? nextEnd : next,
            payments: list.length,
            last,
        });
    }
    return found.sort((a, b) => b.average - a.average);
}
