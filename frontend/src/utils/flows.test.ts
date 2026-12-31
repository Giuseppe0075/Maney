import { describe, expect, it } from 'vitest';
import type { Transaction } from '../types/ledger';
import type { CashFlow } from '../types/reports';
import { addMonths } from './format';
import { fixedCosts, isPeriod, periodRange, shiftPeriod, summarize, usualExpense, periodAs } from './flows';

/** 24 months from January 2025: a salary, a rent that goes up in 2026, and a shop that pays back once. */
const months = Array.from({ length: 24 }, (_, i) => addMonths('2025-01', i));
const salary = months.map(() => 2000);
const rent = months.map((_, i) => (i < 12 ? -700 : -800));
const shop = months.map((_, i) => (i === 14 ? 50 : 0));
const cash = {
    months,
    categories: [
        { kind: 'INCOME', categoryId: 1, name: 'Salary', emoji: null, amounts: salary },
        { kind: 'EXPENSE', categoryId: 2, name: 'Rent', emoji: null, amounts: rent },
        { kind: 'INCOME', categoryId: 3, name: 'Shop', emoji: null, amounts: shop },
    ],
    totals: { income: salary.map((s, i) => s + shop[i]), expense: rent },
} as unknown as CashFlow;

describe('periods', () => {
    it('accepts a year or a month', () => {
        expect(['2026', '2026-02'].every(isPeriod)).toBe(true);
        expect(['2026-13', '26', '', null].some(isPeriod)).toBe(false);
    });
    it('gives the first and last day', () => {
        expect(periodRange('2028-02')).toEqual({ from: '2028-02-01', to: '2028-02-29' });
        expect(periodRange('2026')).toEqual({ from: '2026-01-01', to: '2026-12-31' });
    });
    it('moves by months across years, or by years', () => {
        expect(shiftPeriod('2026-01', -1)).toBe('2025-12');
        expect(shiftPeriod('2026', 1)).toBe('2027');
    });
});

describe('summarize', () => {
    it('compares a month with the average of the twelve before', () => {
        const result = summarize(cash, '2026-03');
        expect(result).toMatchObject({ income: 2050, expense: 800, saved: 1250, comparedMonths: 12 });
        expect(result.rate).toBeCloseTo(1250 / 2050);
        expect(result.sources.map(s => [s.id, s.amount])).toEqual([[1, 2000], [3, 50]]);
        // Two months at 800, ten at 700.
        expect(result.destinations[0].usual).toBeCloseTo((2 * 800 + 10 * 700) / 12);
    });
    it('keeps the income and the expenses of a category apart', () => {
        const home = (kind: string, amount: number) => ({ kind, categoryId: 4, name: 'Home', emoji: null, amounts: [amount], subcategories: [] });
        const both = { months: ['2026-03'], categories: [home('EXPENSE', -100), home('INCOME', 50)], totals: { income: [50], expense: [-100] } } as unknown as CashFlow;
        const result = summarize(both, '2026-03');
        expect(result).toMatchObject({ income: 50, expense: 100, saved: -50 });
        expect(result.sources.map(s => [s.id, s.amount])).toEqual([[4, 50]]);
        expect(result.destinations.map(d => [d.id, d.amount])).toEqual([[4, 100]]);
    });
    it('compares a year with the same months of the year before', () => {
        const partial = { ...cash, months: months.slice(0, 15) } as CashFlow;
        const result = summarize(partial, '2026');
        expect(result.expense).toBe(2400);
        expect(result.destinations[0].usual).toBe(2100);
    });
    it('has nothing to compare the first year with, and no rate without income', () => {
        expect(summarize(cash, '2025').destinations[0].usual).toBeNull();
        expect(summarize(cash, '2030').rate).toBeNull();
    });
    it('averages a cost before a month, and gives 0 for an income', () => {
        expect(usualExpense(rent, months, '2026-02')).toBeCloseTo((800 + 11 * 700) / 12);
        expect(usualExpense(salary, months, '2026-02')).toBe(0);
    });
});

describe('fixedCosts', () => {
    const pay = (date: string, amount: number, note = 'Gym') => ({ id: 1, date, amount, note, kind: 'EXPENSE', counted: true, currency: 'EUR', categoryId: 5, fromAccountId: 7 }) as Transaction;

    it('finds a payment that returns every month', () => {
        const [found] = fixedCosts([pay('2026-10-31', 40), pay('2026-12-01', 40, ' gym '), pay('2026-12-31', 46)], '2027-01-10');
        expect(found).toMatchObject({ amount: 46, average: 42, steady: false, lastOn: '2026-12-31', nextOn: '2027-01-31', payments: 3 });
    });
    it('keeps the last day when the next month is shorter', () => {
        const [found] = fixedCosts([pay('2026-11-30', 40), pay('2026-12-31', 40), pay('2027-01-31', 40)], '2027-02-10');
        expect(found.nextOn).toBe('2027-02-28');
    });
    it('takes a new price, but not a different amount each time', () => {
        const months = ['2026-09-15', '2026-10-15', '2026-11-15', '2026-12-15'];
        expect(fixedCosts([10, 10, 13, 13].map((amount, i) => pay(months[i], amount, 'Streaming')), '2026-12-20')).toHaveLength(1);
        expect(fixedCosts([55, 46, 61, 52].map((amount, i) => pay(months[i], amount, 'Fuel')), '2026-12-20')).toEqual([]);
    });
    it('ignores what is irregular, too different, too few or over', () => {
        expect(fixedCosts([pay('2026-10-01', 40), pay('2026-10-10', 40), pay('2026-12-01', 40)], '2026-12-10')).toEqual([]);
        expect(fixedCosts([pay('2026-10-01', 10), pay('2026-11-01', 100), pay('2026-12-01', 40)], '2026-12-10')).toEqual([]);
        expect(fixedCosts([pay('2026-11-01', 40), pay('2026-12-01', 40)], '2026-12-10')).toEqual([]);
        expect(fixedCosts([pay('2026-06-01', 40), pay('2026-07-01', 40), pay('2026-08-01', 40)], '2026-12-10')).toEqual([]);
    });
});

describe('periodAs', () => {
    it('goes from a year to its current month or December, and back', () => {
        expect(periodAs('month', '2026', '2026-08')).toBe('2026-08');
        expect(periodAs('month', '2025', '2026-08')).toBe('2025-12');
        expect(periodAs('year', '2025-03', '2026-08')).toBe('2025');
    });
    it('leaves a period of the same kind alone', () => {
        expect(periodAs('month', '2026-03', '2026-08')).toBe('2026-03');
        expect(periodAs('year', '2025', '2026-08')).toBe('2025');
    });
});
