import { describe, expect, it } from 'vitest';
import type { ExposureBreakdown, ExposureInstrument } from '../types/analysis';
import type { PerformanceTotal } from '../types/reports';
import {
    breakdownRows,
    fieldErrorEntry,
    gainBreakdown,
    historyTicks,
    intradayTicks,
    periodKey,
    portfolioHistoryQuery,
    RANGE_TABS,
    selectedPeriod,
    unclassifiedInstruments,
    validateExposure,
    type ExposureRow,
} from './analysis';

let nextId = 0;
const row = (key: string | null, weight: string): ExposureRow => ({ id: nextId++, key, weight });

describe('validateExposure', () => {
    it('accepts weights up to 100 and says what is left as "other"', () => {
        const v = validateExposure([row('US', '63,2'), row('JP', '5,1')], 'it-IT');
        expect(v.rowErrors).toEqual([null, null]);
        expect(v.total).toBe(68.3);
        expect(v.other).toBe(31.7);
        expect(v.overTotal).toBe(false);
        expect(v.weights?.map(w => [w.key, w.weight])).toEqual([
            ['US', 63.2],
            ['JP', 5.1],
        ]);
    });

    it('adds in hundredths, without float drift', () => {
        const v = validateExposure([row('A', '0.1'), row('B', '0.2'), row('C', '99.7')], 'en-GB');
        expect(v.total).toBe(100);
        expect(v.other).toBe(0);
    });

    it('allows the factsheet rounding up to 100.05, not beyond', () => {
        expect(validateExposure([row('US', '60.03'), row('JP', '40.02')], 'en-GB').overTotal).toBe(false);
        const over = validateExposure([row('US', '60.03'), row('JP', '40.03')], 'en-GB');
        expect(over.overTotal).toBe(true);
        expect(over.other).toBe(0);
    });

    it('ignores blank rows and flags the incomplete ones', () => {
        const v = validateExposure(
            [row(null, ''), row(null, '5'), row('US', ''), row('JP', 'abc'), row('JP', '1'), row('DE', '1,234'), row('FR', '0'), row('IT', '101')],
            'it-IT',
        );
        expect(v.rowErrors).toEqual([null, 'key', 'weightRequired', 'weight', 'duplicate', 'tooManyDecimals', 'range', 'range']);
        expect(v.weights).toBeNull();
    });

    it('an empty list is valid and clears the dimension', () => {
        const v = validateExposure([], 'it-IT');
        expect(v.weights).toEqual([]);
        expect(v.total).toBe(0);
        expect(v.other).toBe(100);
    });
});

describe('fieldErrorEntry', () => {
    it('reads the entry index of a list field', () => {
        expect(fieldErrorEntry('countries[2].weight', 'countries')).toBe(2);
        expect(fieldErrorEntry('sectors[0].key', 'sectors')).toBe(0);
        expect(fieldErrorEntry('sectors[0].key', 'countries')).toBeNull();
        expect(fieldErrorEntry('countries', 'countries')).toBeNull();
    });
});

describe('breakdownRows', () => {
    const breakdown = (slices: [string, number][], unclassified = 0): ExposureBreakdown => ({
        slices: slices.map(([key, value]) => ({ key, value, weight: value / 100 })),
        unclassified: { value: unclassified, weight: unclassified / 100 },
    });

    it('puts named slices by value, then OTHER, then the unclassified part', () => {
        const rows = breakdownRows(breakdown([['OTHER', 10], ['JP', 5], ['US', 60]], 25));
        expect(rows.map(r => [r.key, r.kind, r.slot])).toEqual([
            ['US', 'slice', 1],
            ['JP', 'slice', 2],
            ['OTHER', 'other', null],
            ['UNCLASSIFIED', 'unclassified', null],
        ]);
    });

    it('colours only the first slices and drops empty parts', () => {
        const rows = breakdownRows(breakdown([['A', 40], ['B', 30], ['C', 20], ['D', 0], ['OTHER', 0]]), 2);
        expect(rows.map(r => [r.key, r.slot])).toEqual([
            ['A', 1],
            ['B', 2],
            ['C', null],
        ]);
    });

    it('is empty without a breakdown or without valued positions', () => {
        expect(breakdownRows(undefined)).toEqual([]);
        expect(breakdownRows({ slices: [], unclassified: { value: 0, weight: null } })).toEqual([]);
    });
});

describe('unclassifiedInstruments', () => {
    const instrument = (id: number, assetClass: ExposureInstrument['assetClass'], countries: boolean, sectors: boolean) =>
        ({ instrumentId: id, name: `I${id}`, isin: '', assetClass, value: 100, weight: 0.5, countries, sectors }) as ExposureInstrument;
    // As the API sends them: `sectors` is true for a non-equity instrument without sector weights.
    const list = [
        instrument(1, 'EQUITY', true, true),
        instrument(2, 'EQUITY', false, false),
        instrument(3, 'COMMODITY', false, true),
        instrument(4, 'BOND', true, true),
    ];

    it('uses the countries for country, region and currency', () => {
        for (const dimension of ['COUNTRY', 'REGION', 'CURRENCY'] as const) {
            expect(unclassifiedInstruments(list, dimension).map(i => i.instrumentId)).toEqual([2, 3]);
        }
    });

    it('follows the sectors flag for sectors', () => {
        expect(unclassifiedInstruments(list, 'SECTOR').map(i => i.instrumentId)).toEqual([2]);
    });
});

describe('historyTicks', () => {
    const days = (from: string, count: number) =>
        Array.from({ length: count }, (_, i) => {
            const d = new Date(`${from}T00:00:00`);
            d.setDate(d.getDate() + i);
            return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
        });

    it('uses days over a short range, ending on the last point', () => {
        const dates = days('2026-11-11', 31);
        const { ticks, unit } = historyTicks(dates, 5);
        expect(unit).toBe('day');
        expect(ticks.length).toBeLessThanOrEqual(5);
        expect(ticks[ticks.length - 1]).toBe('2026-12-11');
    });

    it('uses the first point of each full month over a long range', () => {
        const dates = days('2025-12-11', 366);
        const { ticks, unit } = historyTicks(dates, 20);
        expect(unit).toBe('month');
        expect(ticks[0]).toBe('2026-01-01');
        expect(ticks).toHaveLength(12);
        expect(ticks.every(d => d.endsWith('-01'))).toBe(true);
    });

    it('thins the months to fit', () => {
        expect(historyTicks(days('2025-12-11', 366), 4).ticks.length).toBeLessThanOrEqual(4);
    });

    it('handles no points', () => {
        expect(historyTicks([], 5)).toEqual({ ticks: [], unit: 'day' });
    });
});

describe('value chart periods', () => {
    it('offers the preset ranges from the shortest, then the custom one', () => {
        expect(RANGE_TABS).toEqual(['1D', '1W', '1M', '3M', 'YTD', '1Y', 'ALL', 'CUSTOM']);
    });

    it('asks a preset tab for its range, ignoring the custom dates', () => {
        expect(selectedPeriod('1W', ['2026-01-01', '2026-02-01'])).toEqual({ range: '1W' });
    });

    it('asks for a custom range only once both dates are chosen, earlier date first', () => {
        expect(selectedPeriod('CUSTOM', [null, null])).toBeNull();
        expect(selectedPeriod('CUSTOM', ['2026-01-01', null])).toBeNull();
        expect(selectedPeriod('CUSTOM', ['2026-01-01', '2026-03-31'])).toEqual({ from: '2026-01-01', to: '2026-03-31' });
        expect(selectedPeriod('CUSTOM', ['2026-03-31', '2026-01-01'])).toEqual({ from: '2026-01-01', to: '2026-03-31' });
    });

    it('builds the query of a range or of two dates', () => {
        expect(portfolioHistoryQuery({ range: '1D' })).toEqual({ range: '1D' });
        expect(portfolioHistoryQuery({ from: '2026-01-01', to: '2026-03-31' })).toEqual({ from: '2026-01-01', to: '2026-03-31' });
    });

    it('keys each selection apart, so an answer is matched with the one it was asked for', () => {
        expect(periodKey({ range: '1Y' })).toBe('1Y');
        expect(periodKey({ from: '2026-01-01', to: '2026-03-31' })).toBe('2026-01-01/2026-03-31');
        expect(periodKey({ from: '2026-01-01', to: '2026-04-01' })).not.toBe(periodKey({ from: '2026-01-01', to: '2026-03-31' }));
        expect(periodKey(null)).toBeNull();
    });
});

describe('intradayTicks', () => {
    // Every 5 minutes from `from` to `to` (Rome, winter: UTC+1).
    const session = (from: string, to: string) => {
        const times: number[] = [];
        for (let t = Date.parse(from); t <= Date.parse(to); t += 5 * 60_000) times.push(t);
        return times;
    };
    const rome = (ticks: number[]) => ticks.map(t => new Date(t + 3_600_000).toISOString().slice(11, 16));

    it('puts a full session on whole hours when there is room', () => {
        expect(rome(intradayTicks(session('2026-12-11T08:00:00Z', '2026-12-11T16:30:00Z'), 10))).toEqual([
            '09:00', '10:00', '11:00', '12:00', '13:00', '14:00', '15:00', '16:00', '17:00',
        ]);
    });

    it('spaces them every 2 hours, on even Rome hours, when the chart is narrow', () => {
        expect(rome(intradayTicks(session('2026-12-11T08:00:00Z', '2026-12-11T16:30:00Z'), 5))).toEqual([
            '10:00', '12:00', '14:00', '16:00',
        ]);
    });

    it('uses minutes over the first part of a session', () => {
        expect(rome(intradayTicks(session('2026-12-11T08:00:00Z', '2026-12-11T08:40:00Z'), 5))).toEqual([
            '09:00', '09:10', '09:20', '09:30', '09:40',
        ]);
    });

    it('aligns to the Rome clock in summer too', () => {
        const ticks = intradayTicks(session('2026-07-10T07:00:00Z', '2026-07-10T15:30:00Z'), 10);
        expect(ticks.map(t => new Date(t + 7_200_000).toISOString().slice(11, 16))[0]).toBe('09:00');
    });

    it('gives a span with no round time its first point, and no points no ticks', () => {
        const times = [Date.parse('2026-12-11T08:01:00Z'), Date.parse('2026-12-11T08:03:00Z')];
        expect(intradayTicks(times, 5)).toEqual([times[0]]);
        expect(intradayTicks([], 5)).toEqual([]);
    });
});

describe('gainBreakdown', () => {
    const total = {
        grossGain: 1500,
        netGain: 1100,
        realizedGain: 300.1,
        realizedTaxes: 78,
        estimatedTax: 322,
        fees: 45.5,
        offsettableLosses: 120,
        lossTaxCredit: 31.2,
    } as PerformanceTotal;

    it('splits the gross gain into unrealized and realized', () => {
        expect(gainBreakdown(total)).toEqual({
            unrealized: 1199.9,
            realized: 300.1,
            fees: 45.5,
            taxesPaid: 78,
            estimatedTax: 322,
            gross: 1500,
            net: 1100,
            offsettableLosses: 120,
            lossTaxCredit: 31.2,
        });
    });

    it('has no unrealized figure without a quote', () => {
        expect(gainBreakdown({ ...total, grossGain: null }).unrealized).toBeNull();
    });
});
