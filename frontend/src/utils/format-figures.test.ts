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
