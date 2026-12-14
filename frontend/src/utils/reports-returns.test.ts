import { describe, expect, it } from 'vitest';
import type { CashFlow } from '../types/reports';
import { headlineReturn, trimLeadingEmptyMonths, usesDietz } from './reports';

describe('headlineReturn', () => {
    it('prefers the TWR, even when Modified Dietz is far off (a short round trip in a long period)', () => {
        expect(headlineReturn({ twr: 0.148, gainPct: 1.93 })).toEqual({ value: 0.148, method: 'twr' });
    });

    it('a zero TWR is still a TWR', () => {
        expect(headlineReturn({ twr: 0, gainPct: 0.01 })).toEqual({ value: 0, method: 'twr' });
    });

    it('falls back to Modified Dietz without a TWR, and to nothing without either', () => {
        expect(headlineReturn({ twr: null, gainPct: 0.02 })).toEqual({ value: 0.02, method: 'dietz' });
        expect(headlineReturn({ twr: null, gainPct: null })).toEqual({ value: null, method: null });
        expect(headlineReturn(undefined)).toEqual({ value: null, method: null });
    });

    it('usesDietz says when the footnote is needed', () => {
        expect(usesDietz([{ twr: 0.1, gainPct: 0.1 }, undefined])).toBe(false);
        expect(usesDietz([{ twr: 0.1, gainPct: 0.1 }, { twr: null, gainPct: 0.3 }])).toBe(true);
    });
});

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
