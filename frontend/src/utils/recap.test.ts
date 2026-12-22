import { describe, expect, it } from 'vitest';
import type { CashFlow, NetWorthMonth } from '../types/reports';
import { recap, recapMonths, yearChange } from './recap';
import type { MonthReturn } from './returns';

const cash = { months: ['2025-12', '2026-01', '2026-02', '2026-03'], categories: [], totals: { income: [900, 1000, 2000, 0], expense: [-400, -600, -1000, -50] } } as unknown as CashFlow;
const returns = [
    { month: '2025-10', gain: 5, bought: 100, sold: 0 },
    { month: '2026-01', gain: 10, bought: 300, sold: 100 },
    { month: '2026-02', gain: -4, bought: 0, sold: 50 },
] as MonthReturn[];
const months = recapMonths(cash, returns);

describe('recapMonths', () => {
    it('starts at the first thing that happened and leaves no month out', () => {
        expect(months.map(m => m.month)).toEqual(['2025-10', '2025-11', '2025-12', '2026-01', '2026-02', '2026-03']);
        expect(months[1]).toEqual({ month: '2025-11', income: 0, expense: 0, saved: 0, invested: 0, gain: 0 });
        expect(months[3]).toEqual({ month: '2026-01', income: 1000, expense: 600, saved: 400, invested: 200, gain: 10 });
    });
    it('is empty with no data', () => {
        expect(recapMonths({ ...cash, months: [] }, [])).toEqual([]);
    });
});

describe('recap', () => {
    it('adds a year up and averages only its complete months', () => {
        expect(recap(months, '2026', '2026-03')).toEqual({
            income: 3000,
            expense: 1650,
            saved: 1350,
            invested: 150,
            gain: 6,
            usual: { income: 1500, expense: 800, saved: 700, invested: 75, gain: 3 },
        });
    });
    it('puts a month next to the ones before it', () => {
        const result = recap(months, '2026-01', '2026-03');
        expect(result).toMatchObject({ income: 1000, saved: 400 });
        expect(result.usual?.income).toBe(300);
        expect(recap(months, '2025-10', '2026-03').usual).toBeNull();
    });
});

describe('yearChange', () => {
    const worth = [['2025-11', 100], ['2025-12', 150], ['2026-01', 140], ['2026-02', 210]].map(([month, total]) => ({ month, total }) as NetWorthMonth);
    it('counts from the end of the year before, or from where the history starts', () => {
        expect(yearChange(worth, '2026')).toBe(60);
        expect(yearChange(worth, '2025')).toBe(50);
    });
    it('has nothing to say about a single month or a year without data', () => {
        expect(yearChange(worth.slice(0, 1), '2025')).toBeNull();
        expect(yearChange(worth, '2030')).toBeNull();
    });
});
