import { describe, expect, it } from 'vitest';
import { MONEY_DECIMALS, formatters, keepTogether, parseDecimal } from './format';

describe('formatted figures never wrap', () => {
    it('joins a leading sign to what follows and uses no-break spaces', () => {
        expect(keepTogether('+€14.75')).toBe('+⁠€14.75');
        expect(keepTogether('-€106.93')).toBe('-⁠€106.93');
        expect(keepTogether('+14,75 €')).toBe('+⁠14,75 €');
        expect(keepTogether('38.487,44 €')).toBe('38.487,44 €');
    });

    it('signed figures from the formatters carry the joiner', () => {
        expect(formatters('en-GB').signedMoney(14.75)).toBe('+⁠€14.75');
        expect(formatters('en-GB').signedMoney(-106.93)).toBe('-⁠€106.93');
        expect(formatters('it-IT').signedFraction(0.0568)).toMatch(/^\+⁠5,68\s?%$/);
    });

    it('a pasted signed figure still parses', () => {
        expect(parseDecimal('-\u206014.75', 'en-GB', MONEY_DECIMALS)).toEqual({ value: -14.75, error: null });
    });
});

describe('money input', () => {
    it('pre-fills amounts in the locale form, with grouping and two decimals', () => {
        expect(formatters('it-IT').moneyInput(2150)).toBe('2.150,00');
        expect(formatters('en-GB').moneyInput(2150)).toBe('2,150.00');
        expect(formatters('it-IT').moneyInput(12.5)).toBe('12,50');
        expect(formatters('it-IT').moneyInput(null)).toBe('');
    });

    it.each([2150, 12.5, 0.07, 1234567.89])('reads %s back unchanged', value => {
        for (const locale of ['it-IT', 'en-GB'] as const) {
            expect(parseDecimal(formatters(locale).moneyInput(value), locale, MONEY_DECIMALS)).toEqual({ value, error: null });
        }
    });
});

describe('dayShort', () => {
    it('writes day and short month for chart axes', () => {
        expect(formatters('it-IT').dayShort('2026-12-11')).toBe('11 dic');
        expect(formatters('en-GB').dayShort('2026-12-11')).toBe('11 Dec');
    });
});
