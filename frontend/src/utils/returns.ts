/** Month-by-month result of the investments, from the month-end values and the trades. */
import type { Trade } from '../types/investments';
import type { NetWorthMonth } from '../types/reports';
import { monthOf } from './format';

export interface MonthReturn {
    month: string;
    partial: boolean;
    /** Value at the end minus value at the start, minus the money put in, plus the money taken out. */
    gain: number;
    /** gain over what was at work: the value at the start plus the month's buys (as the API's `returnOnInvested`). */
    rate: number | null;
    bought: number;
    sold: number;
}

/**
 * One entry per month with something invested. A trade's `cashAmount` already carries its fees and taxes: what a buy
 * cost, what a sell yielded. The first month of the history has no month before: it counts only if nothing was held.
 */
export function monthlyReturns(months: readonly NetWorthMonth[], trades: readonly Trade[]): MonthReturn[] {
    const bought = new Map<string, number>();
    const sold = new Map<string, number>();
    for (const trade of trades) {
        const side = trade.side === 'BUY' ? bought : sold;
        const month = monthOf(trade.date);
        side.set(month, (side.get(month) ?? 0) + trade.cashAmount);
    }
    const result: MonthReturn[] = [];
    months.forEach((month, i) => {
        const start = i > 0 ? months[i - 1].investments : 0;
        const buys = bought.get(month.month) ?? 0;
        const sells = sold.get(month.month) ?? 0;
        if (start === 0 && buys === 0) return;
        const gain = month.investments - start - buys + sells;
        const base = start + buys;
        result.push({ month: month.month, partial: month.partial, gain, rate: base > 0 ? gain / base : null, bought: buys, sold: sells });
    });
    return result;
}

/** A year of {@link monthlyReturns}: the gains add up; the rate is over the value at its start plus the year's buys. */
export interface YearReturns {
    year: string;
    /** By month of the year, 0 = January; null where there is nothing. */
    months: (MonthReturn | null)[];
    gain: number;
    rate: number | null;
}

/** The returns by year, newest first. `months` gives each year's value at the start. */
export function byYear(returns: readonly MonthReturn[], months: readonly NetWorthMonth[]): YearReturns[] {
    const years = [...new Set(returns.map(r => r.month.slice(0, 4)))].sort().reverse();
    return years.map(year => {
        const list = returns.filter(r => r.month.startsWith(year));
        const gain = list.reduce((sum, r) => sum + r.gain, 0);
        const start = months.find(m => m.month === `${Number(year) - 1}-12`)?.investments ?? 0;
        const base = start + list.reduce((sum, r) => sum + r.bought, 0);
        return {
            year,
            months: Array.from({ length: 12 }, (_, i) => list.find(r => Number(r.month.slice(5)) === i + 1) ?? null),
            gain,
            rate: base > 0 ? gain / base : null,
        };
    });
}

export interface PricePoint {
    date: string;
    /** In euro. */
    price: number;
}

/** An instrument's price at every month end it was held, from the value and quantity the history keeps. */
export function monthEndPrices(months: readonly NetWorthMonth[], instrumentId: number): PricePoint[] {
    return months.flatMap(month => {
        const held = month.instruments.find(i => i.instrumentId === instrumentId);
        return held && held.value != null && held.quantity > 0 ? [{ date: month.date, price: held.value / held.quantity }] : [];
    });
}

/** Whether the period from `from` to `to` (ISO dates) is under the 30 days the backend needs for a yearly rate. */
export const tooShortForYearly = (from: string, to: string) => (Date.parse(to) - Date.parse(from)) / 86_400_000 < 30;
