import { describe, expect, it } from 'vitest';
import type { CashFlow } from '../types/reports';
import { trimLeadingEmptyMonths } from './reports';

describe('trimLeadingEmptyMonths', () => {
    const cashFlow: CashFlow = {
        currency: 'EUR',
        months: ['2025-09', '2025-10', '2025-11', '2025-12'],
        totals: {
            income: [0, 0, 2400, 0],
            expense: [0, 0, -900, -300],
            net: [0, 0, 1500, -300],
            savingsRate: [null, null, 0.625, null],
            incomeTotal: 2400,
            expenseTotal: -1200,
            netTotal: 1200,
            savingsRateTotal: 0.5,
        },
        categories: [
            {
                kind: 'EXPENSE',
                categoryId: 1,
                name: 'Casa',
                emoji: null,
                amounts: [0, 0, -900, -300],
                total: -1200,
                subcategories: [{ categoryId: 2, name: 'Affitto', emoji: null, amounts: [0, 0, -900, -300], total: -1200 }],
            },
        ],
    };

    it('drops the months before the first income or expense, everywhere, and keeps the totals', () => {
        const trimmed = trimLeadingEmptyMonths(cashFlow);
        expect(trimmed.months).toEqual(['2025-11', '2025-12']);
        expect(trimmed.totals.income).toEqual([2400, 0]);
        expect(trimmed.totals.expense).toEqual([-900, -300]);
        expect(trimmed.totals.net).toEqual([1500, -300]);
        expect(trimmed.totals.savingsRate).toEqual([0.625, null]);
        expect(trimmed.totals.netTotal).toBe(1200);
        expect(trimmed.categories[0].amounts).toEqual([-900, -300]);
        expect(trimmed.categories[0].subcategories[0].amounts).toEqual([-900, -300]);
    });

    it('keeps an empty month in the middle, and leaves the input alone', () => {
        trimLeadingEmptyMonths(cashFlow);
        expect(cashFlow.months).toHaveLength(4);
    });

    it('nothing to trim, or nothing counted at all: returned as it is', () => {
        const started = { ...cashFlow, totals: { ...cashFlow.totals, income: [1, 0, 2400, 0] } };
        expect(trimLeadingEmptyMonths(started)).toBe(started);
        const empty = { ...cashFlow, totals: { ...cashFlow.totals, income: [0, 0, 0, 0], expense: [0, 0, 0, 0] } };
        expect(trimLeadingEmptyMonths(empty)).toBe(empty);
    });
});
