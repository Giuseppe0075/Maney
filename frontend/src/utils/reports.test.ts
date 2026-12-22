import { describe, expect, it } from 'vitest';
import type { NetWorthMonth } from '../types/reports';
import { addMonths, monthOf } from './format';
import { monthTicks } from './reports';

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
