import { describe, expect, it } from 'vitest';
import type { Transaction } from '../types/ledger';
import type { AllocationItem, AutoPostedOccurrence, BudgetProgressItem, Schedule } from '../types/planning';
import { formatters } from './format';
import {
    budgetBar,
    closestToLimit,
    dayOfWeekOf,
    driftAlerts,
    mergeAutoPosted,
    scheduleDescriptor,
    scheduleOn,
    showsProjection,
    templateFromTransaction,
    validateTargets,
} from './planning';

const schedule = (s: Partial<Schedule> & Pick<Schedule, 'schedule'>): Schedule => ({
    dayOfMonth: null,
    dayOfWeek: null,
    month: null,
    intervalMonths: null,
    ...s,
});

describe('scheduleDescriptor', () => {
    it('describes a monthly day, flagging days that some months lack', () => {
        expect(scheduleDescriptor(schedule({ schedule: 'MONTHLY', dayOfMonth: 27 }))).toEqual({ key: 'monthly', day: 27 });
        expect(scheduleDescriptor(schedule({ schedule: 'MONTHLY', dayOfMonth: 28 }))).toEqual({ key: 'monthly', day: 28 });
        expect(scheduleDescriptor(schedule({ schedule: 'MONTHLY', dayOfMonth: 31 }))).toEqual({ key: 'monthlyClamped', day: 31 });
    });

    it('describes every n months, and every 1 month as monthly', () => {
        expect(scheduleDescriptor(schedule({ schedule: 'EVERY_N_MONTHS', dayOfMonth: 5, intervalMonths: 3 }))).toEqual({
            key: 'everyNMonths',
            day: 5,
            count: 3,
        });
        expect(scheduleDescriptor(schedule({ schedule: 'EVERY_N_MONTHS', dayOfMonth: 30, intervalMonths: 6 }))).toEqual({
            key: 'everyNMonthsClamped',
            day: 30,
            count: 6,
        });
        expect(scheduleDescriptor(schedule({ schedule: 'EVERY_N_MONTHS', dayOfMonth: 5, intervalMonths: 1 }))).toEqual({
            key: 'monthly',
            day: 5,
        });
    });

    it('describes weekly and yearly schedules', () => {
        expect(scheduleDescriptor(schedule({ schedule: 'WEEKLY', dayOfWeek: 'MONDAY' }))).toEqual({ key: 'weekly', weekday: 1 });
        expect(scheduleDescriptor(schedule({ schedule: 'WEEKLY', dayOfWeek: 'SUNDAY' }))).toEqual({ key: 'weekly', weekday: 7 });
        expect(scheduleDescriptor(schedule({ schedule: 'YEARLY', month: 12, dayOfMonth: 27 }))).toEqual({
            key: 'yearly',
            month: 12,
            day: 27,
        });
    });

    it('is null while a field the type needs is missing', () => {
        expect(scheduleDescriptor(schedule({ schedule: 'MONTHLY' }))).toBeNull();
        expect(scheduleDescriptor(schedule({ schedule: 'WEEKLY' }))).toBeNull();
        expect(scheduleDescriptor(schedule({ schedule: 'YEARLY', dayOfMonth: 3 }))).toBeNull();
        expect(scheduleDescriptor(schedule({ schedule: 'EVERY_N_MONTHS', dayOfMonth: 3 }))).toBeNull();
    });
});

describe('weekday and day-month names', () => {
    it('names ISO weekdays and days of a month in both languages', () => {
        expect(formatters('it-IT').weekday(1)).toBe('lunedì');
        expect(formatters('en-GB').weekday(7)).toBe('Sunday');
        expect(formatters('it-IT').dayMonth(12, 27)).toBe('27 dicembre');
        expect(formatters('en-GB').dayMonth(2, 29)).toBe('29 February');
    });

    it('signs numbers (percentage points)', () => {
        expect(formatters('it-IT').signedNumber(3.25)).toBe('+\u20603,25'); // word joiner keeps the sign on the number
        expect(formatters('en-GB').signedNumber(-0.5)).toBe('-\u20600.5');
        expect(formatters('en-GB').signedNumber(0)).toBe('0');
    });
});

describe('scheduleOn and dayOfWeekOf', () => {
    it('takes the weekday of a date', () => {
        expect(dayOfWeekOf('2026-12-07')).toBe('MONDAY');
        expect(dayOfWeekOf('2026-12-13')).toBe('SUNDAY');
    });

    it('builds a schedule that falls on a date, with only the fields the type uses', () => {
        expect(scheduleOn('MONTHLY', '2026-03-27')).toEqual(schedule({ schedule: 'MONTHLY', dayOfMonth: 27 }));
        expect(scheduleOn('YEARLY', '2026-03-27')).toEqual(schedule({ schedule: 'YEARLY', dayOfMonth: 27, month: 3 }));
        expect(scheduleOn('WEEKLY', '2026-12-11')).toEqual(schedule({ schedule: 'WEEKLY', dayOfWeek: 'FRIDAY' }));
        expect(scheduleOn('EVERY_N_MONTHS', '2026-03-05')).toEqual(
            schedule({ schedule: 'EVERY_N_MONTHS', dayOfMonth: 5, intervalMonths: 3 }),
        );
    });
});

const transaction = (t: Partial<Transaction>): Transaction => ({
    id: 1,
    date: '2026-11-27',
    kind: 'EXPENSE',
    amount: 850,
    currency: 'EUR',
    fromAccountId: 3,
    toAccountId: null,
    categoryId: 9,
    note: 'Affitto',
    counted: true,
    tags: ['casa'],
    imported: false,
    recurring: false,
    tradeId: null,
    ...t,
});

describe('templateFromTransaction', () => {
    it('makes a monthly template on the same day, starting the day after', () => {
        expect(templateFromTransaction(transaction({}), 'Affitto')).toEqual({
            name: 'Affitto',
            kind: 'EXPENSE',
            amount: 850,
            accountId: 3,
            toAccountId: null,
            categoryId: 9,
            note: 'Affitto',
            tags: ['casa'],
            schedule: 'MONTHLY',
            dayOfMonth: 27,
            dayOfWeek: null,
            month: null,
            intervalMonths: null,
            startOn: '2026-11-28',
            endOn: null,
            autoPost: false,
            active: true,
        });
    });

    it('uses the destination of an income and both accounts of a transfer', () => {
        const income = templateFromTransaction(transaction({ kind: 'INCOME', fromAccountId: null, toAccountId: 4 }), 'Stipendio');
        expect(income?.accountId).toBe(4);
        expect(income?.toAccountId).toBeNull();
        const transfer = templateFromTransaction(transaction({ kind: 'TRANSFER', fromAccountId: 3, toAccountId: 5, categoryId: null }), 'PAC');
        expect(transfer).toMatchObject({ accountId: 3, toAccountId: 5, categoryId: null });
    });

    it('refuses adjustments and trades', () => {
        expect(templateFromTransaction(transaction({ kind: 'ADJUSTMENT' }), 'x')).toBeNull();
        expect(templateFromTransaction(transaction({ kind: 'BUY' }), 'x')).toBeNull();
    });

    it('starts on the 1st of the next month after a month-end transaction', () => {
        expect(templateFromTransaction(transaction({ date: '2026-12-31' }), 'x')?.startOn).toBe('2027-01-01');
    });
});

describe('mergeAutoPosted', () => {
    const posted = (templateId: number, dueOn: string): AutoPostedOccurrence => ({
        templateId,
        dueOn,
        name: 'n',
        transactionId: templateId * 100,
        kind: 'EXPENSE',
        amount: 1,
        currency: 'EUR',
    });

    it('keeps what earlier calls created and adds only new occurrences', () => {
        const first = [posted(1, '2026-11-01'), posted(1, '2026-12-01')];
        expect(mergeAutoPosted(first, [])).toBe(first);
        expect(mergeAutoPosted(first, [posted(1, '2026-12-01'), posted(2, '2026-12-05')])).toEqual([...first, posted(2, '2026-12-05')]);
    });
});

const progress = (p: Partial<BudgetProgressItem>): BudgetProgressItem => ({
    budgetId: 1,
    categoryId: 1,
    name: 'Spesa',
    emoji: null,
    amount: 400,
    carriedOver: 0,
    budget: 400,
    spent: 0,
    remaining: 400,
    pct: 0,
    projected: 0,
    status: 'OK',
    ...p,
});

describe('budgetBar', () => {
    it('fills the share spent when everything is within the budget', () => {
        expect(budgetBar(progress({ spent: 100, projected: 300 }), true)).toEqual({ spent: 25, limit: null, projected: 75 });
        expect(budgetBar(progress({ spent: 100, projected: 300 }), false)).toEqual({ spent: 25, limit: null, projected: null });
    });

    it('extends the scale past the limit for an overspend or an overshooting projection', () => {
        expect(budgetBar(progress({ spent: 500, projected: 500 }), false)).toEqual({ spent: 100, limit: 80, projected: null });
        expect(budgetBar(progress({ spent: 200, projected: 800 }), true)).toEqual({ spent: 25, limit: 50, projected: 100 });
    });

    it('draws nothing for a zero budget with nothing spent, and ignores negative spending (refunds)', () => {
        expect(budgetBar(progress({ budget: 0, spent: 0, projected: 0 }), false)).toEqual({ spent: 0, limit: null, projected: null });
        expect(budgetBar(progress({ spent: -20, projected: -20 }), true)).toEqual({ spent: 0, limit: null, projected: 0 });
    });

    it('shows a projection only inside the current month', () => {
        expect(showsProjection(11, 31)).toBe(true);
        expect(showsProjection(31, 31)).toBe(false);
        expect(showsProjection(0, 31)).toBe(false);
    });
});

describe('closestToLimit', () => {
    it('ranks by share spent, budgets without a share last unless something was spent', () => {
        const items = [
            progress({ budgetId: 1, pct: 0.5 }),
            progress({ budgetId: 2, pct: 1.2 }),
            progress({ budgetId: 3, pct: null, budget: 0, spent: 0 }),
            progress({ budgetId: 4, pct: 0.9 }),
            progress({ budgetId: 5, pct: null, budget: -10, spent: 5 }),
        ];
        expect(closestToLimit(items).map(i => i.budgetId)).toEqual([5, 2, 4]);
        expect(closestToLimit(items, 10).map(i => i.budgetId)).toEqual([5, 2, 4, 1, 3]);
    });
});

const line = (key: string, driftPct: number | null, targetPct: number | null = 20): AllocationItem => ({
    key,
    instrumentId: null,
    name: null,
    missingPrice: false,
    value: 0,
    currentPct: null,
    targetPct,
    driftPct,
    driftAmount: null,
    contribution: null,
    afterPct: null,
    rebalanceAmount: null,
    rebalanceTax: null,
});

describe('driftAlerts', () => {
    it('keeps lines beyond ±5 points, largest drift first', () => {
        const items = [line('EQUITY', 5), line('BOND', -7.5), line('COMMODITY', 5.01), line('OTHER', null), line('MONEY_MARKET', 12, null)];
        expect(driftAlerts(items).map(i => i.key)).toEqual(['BOND', 'COMMODITY']);
    });
});

describe('validateTargets', () => {
    it('accepts targets that sum to 100, with the locale decimal separator', () => {
        const result = validateTargets(
            [
                { key: 'EQUITY', pct: '33,3333' },
                { key: 'BOND', pct: '33,3333' },
                { key: 'COMMODITY', pct: '33,3334' },
            ],
            'it-IT',
        );
        expect(result.sum).toBe(100);
        expect(result.sumOk).toBe(true);
        expect(result.targets).toEqual([
            { key: 'EQUITY', targetPct: 33.3333 },
            { key: 'BOND', targetPct: 33.3333 },
            { key: 'COMMODITY', targetPct: 33.3334 },
        ]);
    });

    it('allows the API tolerance of 0.01 and no more', () => {
        expect(validateTargets([{ key: 'EQUITY', pct: '60' }, { key: 'BOND', pct: '39.99' }], 'en-GB').sumOk).toBe(true);
        const short = validateTargets([{ key: 'EQUITY', pct: '60' }, { key: 'BOND', pct: '39.98' }], 'en-GB');
        expect(short.sumOk).toBe(false);
        expect(short.missing).toBe(0.02);
        expect(short.targets).toBeNull();
    });

    it('reports the missing and the excess points', () => {
        expect(validateTargets([{ key: 'EQUITY', pct: '70' }], 'en-GB').missing).toBe(30);
        expect(validateTargets([{ key: 'EQUITY', pct: '70' }, { key: 'BOND', pct: '40' }], 'en-GB').missing).toBe(-10);
    });

    it('flags each bad row', () => {
        const result = validateTargets(
            [
                { key: null, pct: '10' },
                { key: 'EQUITY', pct: '50' },
                { key: 'EQUITY', pct: '10' },
                { key: 'BOND', pct: 'abc' },
                { key: 'COMMODITY', pct: '0' },
                { key: 'OTHER', pct: '1,23456' },
                { key: null, pct: '' },
            ],
            'it-IT',
        );
        expect(result.rowErrors).toEqual(['key', null, 'duplicate', 'pct', 'range', 'tooManyDecimals', null]);
        expect(result.targets).toBeNull();
    });

    it('treats an empty editor as clearing the targets', () => {
        expect(validateTargets([], 'it-IT')).toMatchObject({ sumOk: true, targets: [] });
        expect(validateTargets([{ key: null, pct: '' }], 'it-IT')).toMatchObject({ sumOk: true, targets: [] });
    });
});
