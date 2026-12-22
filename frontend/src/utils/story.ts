/**
 * Pure figures behind the net worth and this month's pace: why the net worth changed, year by year, how this month's
 * spending compares with the usual one and where today's pace leads. Money in, money out: rounding is left to the formatters.
 */
import type { Transaction } from '../types/ledger';
import type { CashFlow, NetWorthMonth } from '../types/reports';
import { addMonths, monthOf } from './format';

export interface Bridge {
    from: NetWorthMonth;
    to: NetWorthMonth;
    start: number;
    income: number;
    /** Negative. */
    expense: number;
    /** Change of the unrealised gain (value minus cost) of the investments. */
    markets: number;
    /**
     * What the three above don't explain: gains taken by selling, balance corrections, movements left out of the
     * reports, exchange rates.
     */
    other: number;
    end: number;
}

/**
 * Explains the change of net worth between two month ends: total(to) − total(from) = income + expense + markets +
 * other. Null when a month is missing from the cash flow.
 */
export function bridge(months: readonly NetWorthMonth[], cash: CashFlow, fromIndex: number, toIndex = months.length - 1): Bridge | null {
    const from = months[fromIndex];
    const to = months[toIndex];
    if (!from || !to || fromIndex >= toIndex) return null;
    let income = 0;
    let expense = 0;
    for (let i = 0; i < cash.months.length; i++) {
        if (cash.months[i] > from.month && cash.months[i] <= to.month) {
            income += cash.totals.income[i];
            expense += cash.totals.expense[i];
        }
    }
    const markets = to.gains - from.gains;
    return { from, to, start: from.total, income, expense, markets, other: to.total - from.total - income - expense - markets, end: to.total };
}

export interface YearGrowth {
    year: string;
    /** The month-end it is counted from, when that is not the end of the year before: the history starts there. */
    from: string | null;
    /** Income minus expenses. */
    saved: number;
    /** Change of the unrealised gain of the investments. */
    markets: number;
    /** See {@link Bridge.other}. */
    other: number;
    total: number;
}

/** {@link bridge} for every calendar year of the history, newest first. */
export function growthByYear(months: readonly NetWorthMonth[], cash: CashFlow): YearGrowth[] {
    const names = months.map(m => m.month.slice(0, 4));
    return [...new Set(names)]
        .flatMap(year => {
            const before = months.findIndex(m => m.month === `${Number(year) - 1}-12`);
            const start = before >= 0 ? before : names.indexOf(year);
            const end = names.lastIndexOf(year);
            const b = bridge(months, cash, start, end);
            return b ? [{ year, from: before >= 0 ? null : b.from.month, saved: b.income + b.expense, markets: b.markets, other: b.other, total: b.end - b.start }] : [];
        })
        .reverse();
}

/** Counted expenses in euro by date (yyyy-mm-dd). Other currencies are left out: the reports convert them, a list can't. */
export function spentByDay(transactions: readonly Transaction[]): Map<string, number> {
    const days = new Map<string, number>();
    for (const tx of transactions) {
        if (tx.kind !== 'EXPENSE' || !tx.counted || tx.currency !== 'EUR') continue;
        days.set(tx.date, (days.get(tx.date) ?? 0) + tx.amount);
    }
    return days;
}

const daysIn = (month: string) => new Date(Number(month.slice(0, 4)), Number(month.slice(5, 7)), 0).getDate();
const dayIso = (month: string, day: number) => `${month}-${String(day).padStart(2, '0')}`;

export interface Pace {
    daysInMonth: number;
    /** The day of the month of `today`, from 1. */
    today: number;
    /** Spent since the 1st, one figure per day up to today. */
    current: number[];
    /** The same, averaged over the months before, for every day of this month; null without a month to compare. */
    usual: number[] | null;
    /** How many months the average is over. */
    months: number;
}

/**
 * Cumulative spending of this month next to the average of the `back` months before it. A month without any expense is
 * not a month to compare with; the days a shorter month doesn't have keep its last total.
 */
export function pace(transactions: readonly Transaction[], todayIso: string, back = 3): Pace {
    const spent = spentByDay(transactions);
    const month = monthOf(todayIso);
    const daysInMonth = daysIn(month);
    const cumulative = (m: string, days: number) => {
        let sum = 0;
        return Array.from({ length: days }, (_, i) => (sum += spent.get(dayIso(m, i + 1)) ?? 0));
    };
    const past = Array.from({ length: back }, (_, i) => addMonths(month, -1 - i))
        .map(m => cumulative(m, daysIn(m)))
        .filter(days => days[days.length - 1] > 0);
    const day = Number(todayIso.slice(8, 10));
    return {
        daysInMonth,
        today: day,
        current: cumulative(month, day),
        usual:
            past.length === 0
                ? null
                : Array.from({ length: daysInMonth }, (_, i) => past.reduce((sum, days) => sum + days[Math.min(i, days.length - 1)], 0) / past.length),
        months: past.length,
    };
}

export interface MonthlyHabit {
    /** Averages over the last complete months; expense is positive. */
    income: number;
    expense: number;
    saved: number;
    months: number;
}

/** Average income, expenses and savings of the last complete months (at most `back`); null before the first one. */
export function habit(cash: CashFlow, currentMonth: string, back = 12): MonthlyHabit | null {
    const complete = cash.months.map((month, i) => ({ month, i })).filter(m => m.month < currentMonth).slice(-back);
    if (complete.length === 0) return null;
    const mean = (list: readonly number[]) => complete.reduce((sum, m) => sum + list[m.i], 0) / complete.length;
    const income = mean(cash.totals.income);
    const expense = -mean(cash.totals.expense);
    return { income, expense, saved: income - expense, months: complete.length };
}

/**
 * The balance at the end of each of the next `months` months: it grows by the yearly rate, compounded monthly, and
 * `monthly` is added at the end of each month. Index 0 is today.
 */
export function project(start: number, monthly: number, yearlyRate: number, months: number): number[] {
    const factor = (1 + yearlyRate) ** (1 / 12);
    const values = [start];
    for (let i = 0; i < months; i++) values.push(values[i] * factor + monthly);
    return values;
}

/** Months until {@link project} reaches the target; 0 when it already has, null when it doesn't within `limit` months. */
export function monthsToTarget(start: number, monthly: number, yearlyRate: number, target: number, limit = 600): number | null {
    if (start >= target) return 0;
    const index = project(start, monthly, yearlyRate, limit).findIndex(value => value >= target);
    return index < 0 ? null : index;
}
