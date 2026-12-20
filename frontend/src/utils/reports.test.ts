import { describe, expect, it } from 'vitest';
import { fittedMoneyAxis, fittedTicks, moneyAxis, niceTicks } from '../components/charts/style';
import type { CashFlow, NetWorthMonth } from '../types/reports';
import { addMonths, monthOf } from './format';
import { categoryRing, monthSpan, monthsInRange, monthTicks, savingsRateAxis } from './reports';

const month = (m: string) => ({ month: m }) as NetWorthMonth;
const months = (from: string, count: number) => Array.from({ length: count }, (_, i) => month(addMonths(from, i)));

describe('addMonths and monthOf', () => {
    it.each([
        ['2026-01', -1, '2025-12'],
        ['2026-12', 1, '2027-01'],
        ['2026-03', -12, '2025-03'],
        ['2026-05', 0, '2026-05'],
    ])('%s %+d → %s', (from, n, expected) => {
        expect(addMonths(from, n)).toBe(expected);
    });

    it('takes the month of an ISO date', () => {
        expect(monthOf('2026-02-28')).toBe('2026-02');
    });
});

describe('monthSpan', () => {
    it('counts both ends', () => {
        expect(monthSpan('2026-01', '2026-01')).toBe(1);
        expect(monthSpan('2025-11', '2026-02')).toBe(4);
        expect(monthSpan('2016-01', '2025-12')).toBe(120);
    });
});

describe('monthsInRange', () => {
    const history = months('2024-01', 36); // 2024-01 … 2026-12

    it('1Y starts from the month-end a year before the last month', () => {
        const shown = monthsInRange(history, '1Y');
        expect(shown[0].month).toBe('2025-12');
        expect(shown).toHaveLength(13);
    });

    it("YTD starts from last December's close", () => {
        const shown = monthsInRange(months('2024-01', 27), 'YTD'); // last month 2026-03
        expect(shown.map(m => m.month)).toEqual(['2025-12', '2026-01', '2026-02', '2026-03']);
    });

    it('ALL and an empty history are returned as they are', () => {
        expect(monthsInRange(history, 'ALL')).toBe(history);
        expect(monthsInRange([], '1Y')).toEqual([]);
    });

    it('a history shorter than the range shows all of it', () => {
        expect(monthsInRange(months('2026-09', 4), '1Y')).toHaveLength(4);
    });
});

describe('categoryRing', () => {
    const cashFlow = {
        months: ['2026-01', '2026-02'],
        categories: [
            {
                categoryId: 1,
                name: 'Casa',
                emoji: null,
                amounts: [-600, 800],
                total: 200,
                subcategories: [
                    { categoryId: 11, name: 'Affitto', emoji: null, amounts: [-500, -500], total: -1000 },
                    { categoryId: 12, name: 'Rimborsi', emoji: null, amounts: [-100, 1300], total: 1200 },
                ],
            },
            { categoryId: 2, name: 'Spesa', emoji: null, amounts: [-150.1, -200.2], total: -350.3, subcategories: [] },
            { categoryId: 3, name: 'Stipendio', emoji: null, amounts: [2000, 2000], total: 4000, subcategories: [] },
        ],
    } as unknown as CashFlow;

    it('puts each month amount on its own side', () => {
        const january = categoryRing(cashFlow, 0, 'expense');
        expect(january.slices.map(s => [s.name, s.value])).toEqual([
            ['Casa', 600],
            ['Spesa', 150.1],
        ]);
        expect(january.total).toBe(750.1);
        // In February Casa came out positive: it is income that month, not an expense.
        expect(categoryRing(cashFlow, 1, 'expense').slices.map(s => s.name)).toEqual(['Spesa']);
        expect(categoryRing(cashFlow, 1, 'income').slices.map(s => [s.name, s.value])).toEqual([
            ['Stipendio', 2000],
            ['Casa', 800],
        ]);
    });

    it('adds up the same side of every month for the year', () => {
        const year = categoryRing(cashFlow, null, 'expense');
        expect(year.slices.map(s => [s.name, s.value])).toEqual([
            ['Casa', 600],
            ['Spesa', 350.3],
        ]);
        expect(year.slices[0].parts.map(p => [p.name, p.value])).toEqual([
            ['Affitto', 1000],
            ['Rimborsi', 100],
        ]);
    });

    it('gives colours by the year, so a category keeps its colour across months', () => {
        const slot = (month: number | null) =>
            Object.fromEntries(categoryRing(cashFlow, month, 'expense', 1).slices.map(s => [s.name, s.slot]));
        expect(slot(null)).toEqual({ Casa: 1, Spesa: null });
        expect(slot(1)).toEqual({ Spesa: null });
    });
});

describe('niceTicks', () => {
    it('steps from zero in round amounts', () => {
        expect(niceTicks(0, 34000)).toEqual([0, 10000, 20000, 30000, 40000]);
        expect(niceTicks(0, 2600)).toEqual([0, 1000, 2000, 3000]);
        expect(niceTicks(0, 950)).toEqual([0, 250, 500, 750, 1000]);
    });

    it('extends below zero by the same step', () => {
        expect(niceTicks(-1200, 3000)).toEqual([-2000, 0, 2000, 4000]);
    });

    it('handles fractions without drift', () => {
        expect(niceTicks(-1, 0.52)).toEqual([-1, -0.5, 0, 0.5, 1]);
        expect(niceTicks(0, 0.6)).toEqual([0, 0.2, 0.4, 0.6]);
    });

    it('all zeros give a single tick', () => {
        expect(niceTicks(0, 0)).toEqual([0]);
    });

    it('moneyAxis ends the domain on the outer ticks', () => {
        expect(moneyAxis([120, 2600, 400])).toMatchObject({ domain: [0, 3000], ticks: [0, 1000, 2000, 3000] });
    });
});

describe('fittedTicks', () => {
    it('fits the data with a margin instead of starting at zero', () => {
        // 10.000–10.800, plus 5% of the span on each side, rounded out to steps of 500.
        expect(fittedTicks(10000, 10800)).toEqual([9500, 10000, 10500, 11000]);
        expect(fittedTicks(10020, 10060)).toEqual([10000, 10020, 10040, 10060, 10080]);
    });

    it('never steps below the minimum step', () => {
        expect(fittedTicks(10020, 10060, 100)).toEqual([10000, 10100]);
    });

    it('stays at zero or above when the data does, and goes below when it does not', () => {
        expect(fittedTicks(0, 1000)).toEqual([0, 500, 1000, 1500]);
        expect(fittedTicks(-300, 200)).toEqual([-400, -200, 0, 200, 400]);
    });

    it('gives a flat series room around its value', () => {
        expect(fittedTicks(5000, 5000)).toEqual([4600, 4800, 5000, 5200, 5400]);
    });

    it('fittedMoneyAxis steps in exact compact amounts and ends the domain on the outer ticks', () => {
        expect(fittedMoneyAxis([10020, 10060, 10040])).toMatchObject({ domain: [10000, 10100], ticks: [10000, 10100] });
        expect(fittedMoneyAxis([1_200_000, 1_230_000]).ticks).toEqual([1_100_000, 1_200_000, 1_300_000]);
    });
});

describe('monthTicks', () => {
    const labels = months('2025-12', 13).map(m => m.month); // the 1Y range: dic 25 … dic 26

    it('every month when they fit', () => {
        expect(monthTicks(labels, 13)).toEqual(labels);
        expect(monthTicks(labels, 40)).toEqual(labels);
    });

    it('every Nth month counted back from the last, which is always ticked', () => {
        const ticks = monthTicks(labels, 6); // 13 / 6 → every 3rd
        expect(ticks).toEqual(['2025-12', '2026-03', '2026-06', '2026-09', '2026-12']);
        expect(monthTicks(labels, 12)).toEqual(['2025-12', '2026-02', '2026-04', '2026-06', '2026-08', '2026-10', '2026-12']);
    });

    it('the latest month (November included when it is the second to last) is not dropped', () => {
        expect(monthTicks(labels.slice(0, 12), 12)).toContain('2026-11');
    });

    it('no labels or no room', () => {
        expect(monthTicks([], 5)).toEqual([]);
        expect(monthTicks(labels, 0)).toEqual(['2026-12']);
    });
});

describe('savingsRateAxis', () => {
    it('stays within ±100% and says when a month runs off it', () => {
        expect(savingsRateAxis([0.52, 0.48, -50])).toEqual({ ticks: [-1, -0.5, 0, 0.5, 1], clipped: true });
    });

    it('fits the data when nothing is extreme, months without income ignored', () => {
        expect(savingsRateAxis([0.4, null, 0.52])).toEqual({ ticks: [0, 0.2, 0.4, 0.6], clipped: false });
    });
});
