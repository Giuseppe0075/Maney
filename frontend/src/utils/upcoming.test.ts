import { describe, expect, it } from 'vitest';
import type { RecurringTemplate } from '../types/planning';
import { monthlyCommitment, upcoming } from './upcoming';

const template = (extra: Partial<RecurringTemplate>) =>
    ({ active: true, kind: 'EXPENSE', currency: 'EUR', amount: 100, schedule: 'MONTHLY', dayOfMonth: 5, dayOfWeek: null, month: null, intervalMonths: null, startOn: '2026-01-05', endOn: null, nextDueOn: '2026-12-05', ...extra }) as RecurringTemplate;

describe('monthlyCommitment', () => {
    it('spreads each schedule over the months, without transfers and paused ones', () => {
        const result = monthlyCommitment([
            template({}),
            template({ schedule: 'YEARLY', month: 3, amount: 1200 }),
            template({ schedule: 'EVERY_N_MONTHS', intervalMonths: 2, amount: 60 }),
            template({ kind: 'INCOME', amount: 2000 }),
            template({ kind: 'TRANSFER' }),
            template({ active: false }),
        ]);
        expect(result.expense).toBeCloseTo(230);
        expect(result.income).toBe(2000);
    });
    it('counts 52 weeks and a day in a year', () => {
        expect(monthlyCommitment([template({ schedule: 'WEEKLY', dayOfWeek: 'MONDAY', amount: 12 })]).expense * 12).toBeCloseTo((365.25 / 7) * 12);
    });
});

describe('upcoming', () => {
    it('lists every date in the range, soonest first, up to the end of the template', () => {
        const rent = template({});
        const gym = template({ dayOfMonth: 31, nextDueOn: '2026-12-31', startOn: '2026-01-31', endOn: '2027-01-15' });
        expect(upcoming([gym, rent], '2026-12-05', '2027-02-05').map(o => o.date)).toEqual(['2026-12-05', '2026-12-31', '2027-01-05', '2027-02-05']);
    });
    it('leaves out what is paused or finished', () => {
        expect(upcoming([template({ active: false }), template({ nextDueOn: null })], '2026-12-01', '2027-12-01')).toEqual([]);
    });
});
