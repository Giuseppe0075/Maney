import { describe, expect, it } from 'vitest';
import type { ExposureBreakdown, ExposureInstrument } from '../types/analysis';
import type { InceptionFigures } from '../types/reports';
import {
    breakdownRows,
    fieldErrorEntry,
    gainBreakdown,
    historyTicks,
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

describe('gainBreakdown', () => {
    const total = {
        grossGain: 1500,
        netGain: 1100,
        realizedGain: 300.1,
        realizedTaxes: 78,
        estimatedTax: 322,
        fees: 45.5,
    } as InceptionFigures;

    it('splits the gross gain into unrealized and realized', () => {
        expect(gainBreakdown(total)).toEqual({
            unrealized: 1199.9,
            realized: 300.1,
            fees: 45.5,
            taxesPaid: 78,
            estimatedTax: 322,
            gross: 1500,
            net: 1100,
        });
    });

    it('has no unrealized figure without a quote', () => {
        expect(gainBreakdown({ ...total, grossGain: null }).unrealized).toBeNull();
    });
});
