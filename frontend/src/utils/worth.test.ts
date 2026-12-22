import { describe, expect, it } from 'vitest';
import type { NetWorthHistory, NetWorthMonth } from '../types/reports';
import { allMonths, monthsBetween, sheetRows, unbrokenBefore } from './worth';

const list = (...months: string[]) => months.map(month => ({ month }));

describe('allMonths', () => {
    const months = list('2025-11', '2025-12', '2026-01', '2026-02');
    const names = (history: object) => allMonths(history as NetWorthHistory).map(m => m.month);
    it('uses the sheet until the accounts begin, even when investments go further back', () => {
        expect(names({ earlier: list('2025-10', '2025-11', '2025-12'), months, accountsFrom: '2026-01' })).toEqual(['2025-10', '2025-11', '2025-12', '2026-01', '2026-02']);
        // The sheet stops early: no month without its liquidity in between.
        expect(names({ earlier: list('2025-10'), months, accountsFrom: '2026-01' })).toEqual(['2025-10', '2026-01', '2026-02']);
        expect(names({ earlier: list('2025-10', '2025-11'), months, accountsFrom: null })).toEqual(['2025-10', '2025-11']);
    });
    it('keeps every month of Maney without a sheet', () => {
        expect(names({ earlier: [], months, accountsFrom: '2026-01' })).toEqual(['2025-11', '2025-12', '2026-01', '2026-02']);
    });
});

describe('monthsBetween', () => {
    it('counts across years', () => {
        expect(monthsBetween('2024-11', '2026-02')).toBe(15);
        expect(monthsBetween('2026-02', '2026-02')).toBe(0);
    });
});

describe('unbrokenBefore', () => {
    it('keeps the months that lead up to this one without a gap', () => {
        expect(unbrokenBefore(list('2025-10', '2025-11', '2025-12', '2026-01'), '2026-01')).toEqual(list('2025-10', '2025-11', '2025-12'));
        expect(unbrokenBefore(list('2025-09', '2025-11', '2025-12'), '2026-01')).toEqual(list('2025-11', '2025-12'));
    });
    it('has none when the month before is missing', () => {
        expect(unbrokenBefore(list('2025-10', '2025-11'), '2026-01')).toEqual([]);
        expect(unbrokenBefore([], '2026-01')).toEqual([]);
    });
});

describe('sheetRows', () => {
    it('compares the months with a sheet figure, latest first', () => {
        const months = [
            { month: '2026-01', total: 150.3, liquidity: 100.1, reference: { total: 150.1, liquidity: 100.1 } },
            { month: '2026-02', total: 200, liquidity: 120, reference: { total: 260, liquidity: 180 } },
            { month: '2026-03', total: 210, liquidity: 130, reference: null },
        ] as NetWorthMonth[];
        expect(sheetRows(months)).toEqual([
            { month: '2026-02', sheet: 260, maney: 200, difference: -60, liquidity: -60 },
            { month: '2026-01', sheet: 150.1, maney: 150.3, difference: 0.2, liquidity: 0 },
        ]);
    });
});
