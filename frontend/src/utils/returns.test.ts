import { describe, expect, it } from 'vitest';
import type { Trade } from '../types/investments';
import type { NetWorthMonth } from '../types/reports';
import { byYear, monthEndPrices, monthlyReturns, tooShortForYearly } from './returns';

const month = (name: string, investments: number, instruments: unknown[] = []) => ({ month: name, date: `${name}-28`, partial: false, investments, instruments }) as unknown as NetWorthMonth;
const trade = (date: string, side: 'BUY' | 'SELL', cashAmount: number) => ({ date, side, cashAmount }) as Trade;
const history = [month('2025-11', 0), month('2025-12', 1010), month('2026-01', 1100), month('2026-02', 660)];
const trades = [trade('2025-12-10', 'BUY', 1000), trade('2026-01-05', 'BUY', 100), trade('2026-02-10', 'SELL', 500)];

describe('monthlyReturns', () => {
    it('takes out the money put in and adds back the money taken out', () => {
        const result = monthlyReturns(history, trades);
        expect(result.map(r => [r.month, r.gain])).toEqual([['2025-12', 10], ['2026-01', -10], ['2026-02', 60]]);
        expect(result[0].rate).toBeCloseTo(0.01);
        expect(result[1].rate).toBeCloseTo(-10 / 1110);
        expect(result[2].rate).toBeCloseTo(60 / 1100);
    });
    it('sums a year up over what was at work in it', () => {
        const [last, first] = byYear(monthlyReturns(history, trades), history);
        expect(last).toMatchObject({ year: '2026', gain: 50 });
        expect(last.rate).toBeCloseTo(50 / (1010 + 100));
        expect(last.months.map(m => m !== null)).toEqual([true, true, ...Array(10).fill(false)]);
        expect(first).toMatchObject({ year: '2025', gain: 10 });
    });
});

describe('monthEndPrices', () => {
    it('divides value by quantity where the instrument was held and priced', () => {
        const held = (value: number | null, quantity: number) => [{ instrumentId: 3, value, quantity }];
        expect(monthEndPrices([month('2026-01', 0, held(100, 4)), month('2026-02', 0, held(null, 4)), month('2026-03', 0, held(0, 0)), month('2026-04', 0)], 3)).toEqual([{ date: '2026-01-28', price: 25 }]);
    });
});

describe('tooShortForYearly', () => {
    it('needs thirty days, as the backend does', () => {
        expect(tooShortForYearly('2026-12-16', '2026-12-23')).toBe(true);
        expect(tooShortForYearly('2026-11-24', '2026-12-23')).toBe(true);
        expect(tooShortForYearly('2026-11-23', '2026-12-23')).toBe(false);
    });
});
