import { describe, expect, it } from 'vitest';
import type { Transaction } from '../types/ledger';
import type { CashFlow, NetWorthMonth } from '../types/reports';
import { bridge, growthByYear, habit, monthsToTarget, pace, project, spentByDay } from './story';

const month = (name: string, total: number, gains: number) => ({ month: name, total, gains }) as NetWorthMonth;
const cash = { months: ['2026-01', '2026-02', '2026-03'], categories: [], totals: { income: [1000, 1000, 500], expense: [-400, -600, -100] } } as unknown as CashFlow;
const spend = (date: string, amount: number, extra: Partial<Transaction> = {}) => ({ date, amount, kind: 'EXPENSE', counted: true, currency: 'EUR', ...extra }) as Transaction;

describe('bridge', () => {
    const months = [month('2026-01', 5000, 100), month('2026-02', 5450, 150), month('2026-03', 5900, 160)];

    it('explains the change with the months after the start, and leaves what is left in "other"', () => {
        const result = bridge(months, cash, 0);
        expect(result).toMatchObject({ start: 5000, income: 1500, expense: -700, markets: 60, other: 40, end: 5900 });
        expect(result!.start + result!.income + result!.expense + result!.markets + result!.other).toBe(result!.end);
    });
    it('has nothing to say about a month against itself', () => {
        expect(bridge(months, cash, 2)).toBeNull();
        expect(bridge(months, cash, 7)).toBeNull();
    });
});

describe('growthByYear', () => {
    const flow = { months: ['2025-11', '2025-12', '2026-01', '2026-02'], categories: [], totals: { income: [900, 1000, 1000, 1000], expense: [-900, -400, -600, -1200] } } as unknown as CashFlow;
    const months = [month('2025-11', 5000, 100), month('2025-12', 5650, 150), month('2026-01', 6000, 100), month('2026-02', 5800, 90)];

    it('counts each year from the end of the one before, newest first', () => {
        expect(growthByYear(months, flow)).toEqual([
            { year: '2026', from: null, saved: 200, markets: -60, other: 10, total: 150 },
            // The history begins in November: what came before is not this year's growth.
            { year: '2025', from: '2025-11', saved: 600, markets: 50, other: 0, total: 650 },
        ]);
    });
    it('leaves out a year with a single month and nothing before it', () => {
        expect(growthByYear(months.slice(0, 1), flow)).toEqual([]);
        expect(growthByYear(months.slice(1, 3), flow).map(y => y.year)).toEqual(['2026']);
    });
});

describe('spentByDay', () => {
    it('counts only expenses in euro that the reports count', () => {
        const days = spentByDay([spend('2026-03-01', 10), spend('2026-03-01', 5), spend('2026-03-02', 7, { counted: false }), spend('2026-03-02', 7, { currency: 'USD' }), spend('2026-03-02', 7, { kind: 'TRANSFER' })]);
        expect([...days]).toEqual([['2026-03-01', 15]]);
    });
});

describe('pace', () => {
    it('averages the months before that have expenses, day by day', () => {
        const result = pace([spend('2026-03-02', 30), spend('2026-02-01', 100), spend('2026-02-28', 20), spend('2026-01-03', 50)], '2026-03-03');
        expect(result.current).toEqual([0, 30, 30]);
        expect(result.months).toBe(2);
        expect(result.usual).toHaveLength(31);
        expect(result.usual!.slice(0, 3)).toEqual([50, 50, 75]);
        // February's last total holds for the days it doesn't have.
        expect(result.usual![30]).toBe((120 + 50) / 2);
    });
    it('has no usual level without earlier expenses', () => {
        expect(pace([spend('2026-03-02', 30)], '2026-03-03').usual).toBeNull();
    });
});

describe('habit', () => {
    it('averages complete months only', () => {
        const h = habit(cash, '2026-03');
        expect(h).toEqual({ income: 1000, expense: 500, saved: 500, months: 2 });
    });
    it('is null when there is nothing to average', () => {
        expect(habit(cash, '2026-01')).toBeNull();
    });
});

describe('project', () => {
    it('adds the monthly sum at the end of each month', () => {
        expect(project(100, 10, 0, 3)).toEqual([100, 110, 120, 130]);
    });
    it('compounds monthly up to the yearly rate', () => {
        expect(project(100, 0, 0.12, 12)[12]).toBeCloseTo(112, 10);
    });
    it('finds the month a target is reached in', () => {
        expect(monthsToTarget(100, 10, 0, 125)).toBe(3);
        expect(monthsToTarget(100, 10, 0, 100)).toBe(0);
        expect(monthsToTarget(100, 0, 0, 125)).toBeNull();
    });
});
