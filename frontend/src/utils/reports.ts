import type { CashFlow } from '../types/reports';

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

/**
 * The month labels to tick on an axis that fits `maxTicks` of them: every Nth month counted back from the last, so the
 * latest (possibly partial) month is always labelled and the spacing is even.
 */
export function monthTicks<T>(labels: readonly T[], maxTicks: number): T[] {
    if (labels.length === 0) return [];
    const step = Math.max(1, Math.ceil(labels.length / Math.max(1, maxTicks)));
    return labels.filter((_, i) => (labels.length - 1 - i) % step === 0);
}
