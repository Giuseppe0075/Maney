import { niceTicks } from '../components/charts/style';
import type { CashFlow, NetWorthMonth } from '../types/reports';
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

export type CashFlowSide = 'income' | 'expense';

/** A part of the category ring: a category, or one of its subcategories in the outer ring. */
export interface RingPart {
    key: string;
    /** Null: uncategorized (a category) or the parent's own transactions (a subcategory). */
    name: string | null;
    emoji: string | null;
    /** Positive, on either side. */
    value: number;
}

export interface RingSlice extends RingPart {
    categoryId: number | null;
    /** Colour slot (1-based) of the biggest categories of the year; null for the smaller ones. */
    slot: number | null;
    /** Subcategories, biggest first; empty for a category without them. */
    parts: RingPart[];
}

/** Categories of the ring with a colour of their own, one per chart colour slot; the smaller ones share a neutral one. */
export const RING_COLORED = 7;

const cents = (value: number) => Math.round(value * 100) / 100;

/**
 * One side of a month (or of the whole year, `month` null) by category, biggest first, for the category ring. A month
 * counts each category on the side its amount falls on, as the totals do: a category that came out positive in a month
 * (a refund, a gift received) is income for that month. Colour slots go to the categories that are biggest over the
 * year, so a category keeps its colour from month to month.
 */
export function categoryRing(
    cashFlow: CashFlow,
    month: number | null,
    side: CashFlowSide,
    colored = RING_COLORED,
): { slices: RingSlice[]; total: number } {
    const onSide = (amount: number) => Math.max(0, side === 'income' ? amount : -amount);
    const sum = (amounts: number[], only: number | null) =>
        cents((only === null ? amounts : [amounts[only] ?? 0]).reduce((total, amount) => total + onSide(amount), 0));
    const key = (categoryId: number | null) => String(categoryId);

    const slots = new Map(
        cashFlow.categories
            .map(category => ({ key: key(category.categoryId), year: sum(category.amounts, null) }))
            .filter(c => c.year > 0)
            .sort((a, b) => b.year - a.year)
            .slice(0, colored)
            .map((c, index) => [c.key, index + 1]),
    );
    const slices = cashFlow.categories
        .map(category => ({
            key: key(category.categoryId),
            categoryId: category.categoryId,
            name: category.name,
            emoji: category.emoji,
            value: sum(category.amounts, month),
            slot: slots.get(key(category.categoryId)) ?? null,
            parts: category.subcategories
                .map(sub => ({
                    key: `${key(category.categoryId)}:${key(sub.categoryId)}`,
                    name: sub.name,
                    emoji: sub.emoji,
                    value: sum(sub.amounts, month),
                }))
                .filter(part => part.value > 0)
                .sort((a, b) => b.value - a.value),
        }))
        .filter(slice => slice.value > 0)
        .sort((a, b) => b.value - a.value);
    return { slices, total: cents(slices.reduce((total, slice) => total + slice.value, 0)) };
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
