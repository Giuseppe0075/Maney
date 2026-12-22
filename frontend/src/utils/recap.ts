/** The net worth page's recap: what came in, went out, was kept, was invested and was earned in a month or a year. */
import type { CashFlow, NetWorthMonth } from '../types/reports';
import { isYear, type Period } from './flows';
import { addMonths } from './format';
import type { MonthReturn } from './returns';

export const RECAP_PARTS = ['income', 'expense', 'saved', 'invested', 'gain'] as const;
export type RecapPart = (typeof RECAP_PARTS)[number];

/** Expense is positive; invested is what was bought minus what was sold; gain is the investments' own. */
export type RecapMonth = { month: string } & Record<RecapPart, number>;

export type Recap = Record<RecapPart, number> & {
    /**
     * What a month usually looks like: for a year the average of its complete months, for a month the average of up to
     * twelve months before it. Null without one.
     */
    usual: Record<RecapPart, number> | null;
};

/** Every month from the first with a movement or an investment to the last, oldest first and without gaps. */
export function recapMonths(cash: CashFlow, returns: readonly MonthReturn[]): RecapMonth[] {
    const names = [...cash.months, ...returns.map(r => r.month)].sort();
    if (names.length === 0) return [];
    const result: RecapMonth[] = [];
    for (let month = names[0]; month <= names[names.length - 1]; month = addMonths(month, 1)) {
        const i = cash.months.indexOf(month);
        const own = returns.find(r => r.month === month);
        const income = i < 0 ? 0 : cash.totals.income[i];
        // `0 -` rather than a minus sign: no "-0" in a month without expenses.
        const expense = i < 0 ? 0 : 0 - cash.totals.expense[i];
        result.push({ month, income, expense, saved: income - expense, invested: own ? own.bought - own.sold : 0, gain: own?.gain ?? 0 });
    }
    return result;
}

const add = (list: readonly RecapMonth[], divisor = 1) =>
    Object.fromEntries(RECAP_PARTS.map(part => [part, list.reduce((sum, m) => sum + m[part], 0) / divisor])) as Record<RecapPart, number>;

export function recap(months: readonly RecapMonth[], period: Period, currentMonth: string): Recap {
    const like = months.filter(m => (isYear(period) ? m.month.startsWith(period) && m.month < currentMonth : m.month < period && m.month >= addMonths(period, -12)));
    return { ...add(months.filter(m => m.month.startsWith(period))), usual: like.length > 0 ? add(like, like.length) : null };
}

/**
 * How much the net worth has changed in a year so far: from the end of the year before or, when the history starts
 * later, from its first month. Null with nothing to compare.
 */
export function yearChange(months: readonly NetWorthMonth[], year: string): number | null {
    const own = months.filter(m => m.month.startsWith(year));
    const start = months.find(m => m.month === `${Number(year) - 1}-12`) ?? own[0];
    const end = own[own.length - 1];
    return start && end && start !== end ? end.total - start.total : null;
}
