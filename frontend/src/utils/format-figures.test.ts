import { describe, expect, it } from 'vitest';
import { MONEY_DECIMALS, formatters, keepTogether, parseDecimal, scramble } from './format';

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

describe('hidden amounts', () => {
    const L = '[A-Z2-9]{2,4}';
    it('scrambles money and quantities but keeps the symbol, the sign, percentages and prices', () => {
        const it_ = formatters('it-IT', true);
        const en = formatters('en-GB', true);
        expect(it_.money(12345.67)).toMatch(new RegExp(`^${L}\u00a0€$`));
        expect(en.money(12345.67)).toMatch(new RegExp(`^€${L}$`));
        expect(it_.money(-50)).toMatch(new RegExp(`^-\u2060${L}\u00a0€$`));
        expect(en.signedMoney(14.75)).toMatch(new RegExp(`^\\+\u2060€${L}$`));
        expect(it_.amount(1234.5)).toMatch(new RegExp(`^${L}$`));
        expect(en.compactMoney(1_200_000)).toMatch(new RegExp(`^€${L}$`));
        expect(it_.quantity(3.25)).toMatch(new RegExp(`^${L}$`));
        expect(it_.money(null)).toBe(formatters('it-IT').money(null));
        expect(en.signedPct(4.19)).toBe(formatters('en-GB').signedPct(4.19));
        expect(en.price(101.5, 'USD')).toBe(formatters('en-GB').price(101.5, 'USD'));
        expect(it_.moneyInput(2150)).toBe('2.150,00');
    });

    it('gives equal amounts on the same screen different codes, and the same codes when the screen renders again', async () => {
        const f = formatters('it-IT', true);
        const round = () => [f.money(0), f.money(0), f.money(0), f.signedMoney(25.5), f.money(25.5)];
        const first = round();
        // Two short random codes can match by chance (rarely), so at least two of the three must differ.
        expect(new Set(first.slice(0, 3)).size).toBeGreaterThan(1);
        await new Promise(resolve => setTimeout(resolve, 0));
        expect(round()).toEqual(first);
    });

    it('scrambles the same value and salt the same way and different values differently', () => {
        expect(scramble(1458.72)).toBe(scramble(1458.72));
        expect(scramble(1458.72, 'a')).not.toBe(scramble(1458.72, 'b'));
        const seen = new Set([1, 2, 10, 100, 1458.72, 1458.73, 99999].map(v => scramble(v)));
        expect(seen.size).toBe(7);
        expect(new Set([1, 10, 100, 1000, 10000, 100000].map(v => scramble(v).length)).size).toBeGreaterThan(1);
    });

    it('uses 2 to 4 capitals and digits, never only digits', () => {
        for (let v = 0; v < 3000; v++) {
            const text = scramble(v / 7);
            expect(text).toMatch(/^[A-HJ-NP-Z2-9]{2,4}$/);
            expect(text).toMatch(/[A-Z]/);
        }
    });
});
