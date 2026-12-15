import { describe, expect, it } from 'vitest';
import { MONEY_DECIMALS, QUANTITY_DECIMALS, TRADE_AMOUNT_DECIMALS, appTimeZoneOffset, formatters, parseDecimal } from './format';

const money = (text: string, locale: 'it-IT' | 'en-GB') => parseDecimal(text, locale, MONEY_DECIMALS);

describe('parseDecimal in Italian', () => {
    it.each([
        ['1.000', 1000],
        ['250.000', 250000],
        ['1.000.000', 1000000],
        ['1.234,56', 1234.56],
        ['12,5', 12.5],
        ['12,50', 12.5],
        ['12.50', 12.5],
        ['0.5', 0.5],
        ['-3', -3],
        ['−3,5', -3.5],
        ['1 234,56', 1234.56],
    ])('reads %s as %d', (text, value) => {
        expect(money(text, 'it-IT')).toEqual({ value, error: null });
    });

    it('reads 0,125 as a decimal, refused for money and accepted for a quantity', () => {
        expect(money('0,125', 'it-IT')).toEqual({ value: null, error: 'tooManyDecimals' });
        expect(parseDecimal('0,125', 'it-IT', QUANTITY_DECIMALS)).toEqual({ value: 0.125, error: null });
    });

    it('treats a lone dot followed by 3 digits after a leading 0 as decimal', () => {
        expect(parseDecimal('0.125', 'it-IT', QUANTITY_DECIMALS)).toEqual({ value: 0.125, error: null });
    });

    it('refuses repeated decimal separators and bad grouping', () => {
        expect(money('1,000,000', 'it-IT').error).toBe('invalid');
        expect(money('1.00.000', 'it-IT').error).toBe('invalid');
        expect(money('12.34,5,6', 'it-IT').error).toBe('invalid');
    });
});

describe('parseDecimal in English', () => {
    it.each([
        ['1,000', 1000],
        ['1,000,000', 1000000],
        ['1,234.56', 1234.56],
        ['12.5', 12.5],
        ['12,50', 12.5],
    ])('reads %s as %d', (text, value) => {
        expect(money(text, 'en-GB')).toEqual({ value, error: null });
    });

    it('reads a lone dot as decimal, so 1.000 is 1', () => {
        expect(parseDecimal('1.000', 'en-GB', QUANTITY_DECIMALS)).toEqual({ value: 1, error: null });
        expect(money('1.000', 'en-GB')).toEqual({ value: null, error: 'tooManyDecimals' });
    });
});

describe('parseDecimal edge cases', () => {
    it('returns no value and no error for empty input', () => {
        expect(money('', 'it-IT')).toEqual({ value: null, error: null });
        expect(money('   ', 'en-GB')).toEqual({ value: null, error: null });
    });

    it.each(['abc', '12a', '1e3', '-', ',', '--3', '3-'])('refuses %s', text => {
        expect(money(text, 'it-IT').error).toBe('invalid');
    });

    it('counts decimals on the text, not on the parsed number', () => {
        expect(money('12,500', 'it-IT')).toEqual({ value: null, error: 'tooManyDecimals' });
        expect(money('12,10', 'it-IT')).toEqual({ value: 12.1, error: null });
    });
});

describe('trade amounts', () => {
    it('accept up to 4 decimals', () => {
        expect(parseDecimal('3,2133', 'it-IT', TRADE_AMOUNT_DECIMALS)).toEqual({ value: 3.2133, error: null });
        expect(parseDecimal('3,21335', 'it-IT', TRADE_AMOUNT_DECIMALS).error).toBe('tooManyDecimals');
    });

    it('show 2 to 4 decimals', () => {
        const strip = (text: string) => text.replace(/\u2060/g, '').replace(/[\s\u00a0\u202f]/g, ' ');
        const fmt = formatters('it-IT');
        expect(strip(fmt.tradeMoney(3.2133))).toBe('3,2133 €');
        expect(strip(fmt.tradeMoney(50))).toBe('50,00 €');
        expect(strip(fmt.tradeMoney(-3.2134, true))).toBe('-3,2134 €');
    });
});

describe('times of day', () => {
    it('shows the time in Rome, 24-hour, whatever the instant is written in', () => {
        expect(formatters('it-IT').time('2026-12-11T08:05:00Z')).toBe('09:05');
        expect(formatters('en-GB').time('2026-12-11T16:30:00Z')).toBe('17:30');
        // Summer time: two hours ahead of UTC.
        expect(formatters('it-IT').time(Date.parse('2026-07-10T07:00:00Z'))).toBe('09:00');
    });

    it('shows a dash for no time or an unreadable one', () => {
        expect(formatters('it-IT').time(null)).toBe('—');
        expect(formatters('it-IT').time('')).toBe('—');
        expect(formatters('it-IT').time('later')).toBe('—');
    });

    it('knows the Rome offset in winter and in summer', () => {
        expect(appTimeZoneOffset(Date.parse('2026-12-11T08:00:00Z'))).toBe(3_600_000);
        expect(appTimeZoneOffset(Date.parse('2026-07-10T08:00:00Z'))).toBe(7_200_000);
    });

    it('names the session day without the year', () => {
        expect(formatters('it-IT').weekdayDayMonth('2026-12-11')).toBe('venerdì 11 dicembre');
        expect(formatters('en-GB').weekdayDayMonth('2026-12-11')).toBe('Friday 11 December');
    });
});
