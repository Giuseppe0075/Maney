import { niceTicks } from '../components/charts/style';
import type { CashFlowCategory, NetWorthMonth } from '../types/reports';
import { addMonths } from './format';

export type HistoryRange = '1Y' | 'YTD' | 'ALL';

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

/** The largest income (positive totals) or expense (negative totals) categories, biggest first. */
export function topCategories(categories: CashFlowCategory[], kind: 'income' | 'expense', count: number) {
    return categories
        .filter(c => (kind === 'income' ? c.total > 0 : c.total < 0))
        .sort((a, b) => Math.abs(b.total) - Math.abs(a.total))
        .slice(0, count);
}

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
