/** Net worth over the months Maney knows and, before them, those only the imported sheet knows. */
import type { MonthEnd, NetWorthHistory, NetWorthMonth } from '../types/reports';
import { addMonths } from './format';

/** Liquidity differences over this (€) mean something is missing in Maney; smaller ones are rounding. */
export const LIQUIDITY_TOLERANCE = 1;

/** The months whose accounts Maney knows: before them it may know the investments, but not the liquidity. */
export const knownMonths = <T extends { month: string }>(months: readonly T[], accountsFrom: string | null): T[] => (accountsFrom ? months.filter(m => m.month >= accountsFrom) : []);

/** Every month end there is, oldest first: the sheet's until the accounts begin; without a sheet, what Maney has. */
export const allMonths = ({ earlier, months, accountsFrom }: NetWorthHistory): MonthEnd[] => (earlier.length > 0 ? [...earlier, ...knownMonths(months, accountsFrom)] : months);

/** How many months after `from` is `to`. */
export function monthsBetween(from: string, to: string): number {
    return (Number(to.slice(0, 4)) - Number(from.slice(0, 4))) * 12 + Number(to.slice(5, 7)) - Number(from.slice(5, 7));
}

/** The months just before `month`, back to the first one missing: a sheet can skip months, or stop before Maney starts. */
export function unbrokenBefore<T extends { month: string }>(months: readonly T[], month: string): T[] {
    const past = months.filter(m => m.month < month);
    let start = past.length;
    while (start > 0 && past[start - 1].month === addMonths(month, start - 1 - past.length)) start--;
    return past.slice(start);
}

export interface SheetRow {
    month: string;
    sheet: number;
    maney: number;
    difference: number;
    /** The part of the difference that is in the accounts: the rest is what the investments were valued at. */
    liquidity: number;
}

const cents = (value: number) => Math.round(value * 100) / 100;

/** The months both Maney and the sheet know, latest first. */
export function sheetRows(months: readonly NetWorthMonth[]): SheetRow[] {
    return months
        .flatMap(({ month, total, liquidity, reference }) =>
            reference ? [{ month, sheet: reference.total, maney: total, difference: cents(total - reference.total), liquidity: cents(liquidity - reference.liquidity) }] : [],
        )
        .reverse();
}
