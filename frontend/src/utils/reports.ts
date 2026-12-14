import { niceTicks } from '../components/charts/style';
import type { CashFlow, CashFlowCategory, NetWorthMonth, PerformancePeriod } from '../types/reports';
import { addMonths } from './format';

export const HISTORY_RANGES = ['1Y', 'YTD', 'ALL'] as const;
export type HistoryRange = (typeof HISTORY_RANGES)[number];

/** The positions of a month valued at a trade price for lack of a market close. */
export const estimatedNames = (m: NetWorthMonth) => m.instruments.filter(i => i.estimated).map(i => i.name);

/** The months a range shows, the starting month-end included (YTD starts from last December's close). */
export function monthsInRange(months: NetWorthMonth[], range: HistoryRange): NetWorthMonth[] {
    if (range === 'ALL' || months.length === 0) return months;
    const last = months[months.length - 1].month;
    const first = range === '1Y' ? addMonths(last, -12) : `${Number(last.slice(0, 4)) - 1}-12`;
    return months.filter(m => m.month >= first);
}

/** Number of months from `from` to `to` (yyyy-MM), both included. */
export const monthSpan = (from: string, to: string) =>
    (Number(to.slice(0, 4)) - Number(from.slice(0, 4))) * 12 + Number(to.slice(5, 7)) - Number(from.slice(5, 7)) + 1;

/**
 * The cash flow without its leading months that count nothing (no income, no expense): "all time" starts from the oldest
 * transaction, which is often an opening balance months before the first counted one. Totals are unchanged (they only
 * lose zeros); an all-empty range is returned as it is.
 */
export function trimLeadingEmptyMonths(cashFlow: CashFlow): CashFlow {
    const { totals } = cashFlow;
    const first = cashFlow.months.findIndex((_, i) => totals.income[i] !== 0 || totals.expense[i] !== 0);
    if (first <= 0) return cashFlow;
    const from = <T,>(list: T[]) => list.slice(first);
    return {
        ...cashFlow,
        months: from(cashFlow.months),
        totals: {
            ...totals,
            income: from(totals.income),
            expense: from(totals.expense),
            net: from(totals.net),
            savingsRate: from(totals.savingsRate),
        },
        categories: cashFlow.categories.map(category => ({
            ...category,
            amounts: from(category.amounts),
            subcategories: category.subcategories.map(sub => ({ ...sub, amounts: from(sub.amounts) })),
        })),
    };
}

/** The largest income (positive totals) or expense (negative totals) categories, biggest first. */
export function topCategories(categories: CashFlowCategory[], kind: 'income' | 'expense', count: number) {
    return categories
        .filter(c => (kind === 'income' ? c.total > 0 : c.total < 0))
        .sort((a, b) => Math.abs(b.total) - Math.abs(a.total))
        .slice(0, count);
}

/**
 * The month labels to tick on an axis that fits `maxTicks` of them: every Nth month counted back from the last, so the
 * latest (possibly partial) month is always labelled and the spacing is even.
 */
export function monthTicks<T>(labels: readonly T[], maxTicks: number): T[] {
    if (labels.length === 0) return [];
    const step = Math.max(1, Math.ceil(labels.length / Math.max(1, maxTicks)));
    return labels.filter((_, i) => (labels.length - 1 - i) % step === 0);
}

/**
 * The return % to show for a period: the time-weighted return, which a short buy-and-sell inside a long period can't
 * blow up; the Modified Dietz figure only when there is no TWR (it can then be read with that caveat).
 */
export function headlineReturn(period: Pick<PerformancePeriod, 'twr' | 'gainPct'> | undefined): {
    value: number | null;
    method: 'twr' | 'dietz' | null;
} {
    if (period?.twr != null) return { value: period.twr, method: 'twr' };
    if (period?.gainPct != null) return { value: period.gainPct, method: 'dietz' };
    return { value: null, method: null };
}

/** Whether any of these periods falls back to Modified Dietz (so the "°" footnote is needed). */
export const usesDietz = (periods: (Pick<PerformancePeriod, 'twr' | 'gainPct'> | undefined)[]) =>
    periods.some(period => headlineReturn(period).method === 'dietz');

/** The savings-rate axis stops at ±100%: a month with almost no income (e.g. the current one) would flatten the rest. */
export const RATE_FLOOR = -1;
export const RATE_CEILING = 1;

/** Ticks for the savings-rate axis (fractions), and whether some month runs off it. */
export function savingsRateAxis(rates: (number | null)[]) {
    const known = rates.filter((rate): rate is number => rate != null);
    const ticks = niceTicks(
        Math.max(Math.min(0, ...known), RATE_FLOOR),
        Math.min(Math.max(0, ...known), RATE_CEILING),
    );
    const clipped = known.some(rate => rate < RATE_FLOOR || rate > RATE_CEILING);
    return { ticks, clipped };
}
