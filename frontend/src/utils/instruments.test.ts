import { describe, expect, it } from 'vitest';
import { addInstrumentRequest, instrumentQuery, isinError, normalizeIsin, parseTaxRate, taxRatePercent } from './instruments';

describe('normalizeIsin', () => {
    it('removes blanks and upper-cases', () => {
        expect(normalizeIsin(' ie00 b4l5\ty983 ')).toBe('IE00B4L5Y983');
    });
});

describe('isinError', () => {
    it('accepts valid ISINs of different countries, typed loosely', () => {
        expect(isinError('IE00B4L5Y983')).toBeNull();
        expect(isinError('US0378331005')).toBeNull();
        expect(isinError('DE000A0F5UF5')).toBeNull();
        expect(isinError('ie00 b4l5 y983')).toBeNull();
    });

    it('asks for a value when blank', () => {
        expect(isinError('')).toBe('required');
        expect(isinError('   ')).toBe('required');
    });

    it('refuses the wrong shape', () => {
        expect(isinError('IE00B4L5Y98')).toBe('format');
        expect(isinError('IE00B4L5Y9833')).toBe('format');
        expect(isinError('1E00B4L5Y983')).toBe('format');
        expect(isinError('IE00B4L5Y98X')).toBe('format');
    });

    it('refuses a wrong check digit (a typo)', () => {
        expect(isinError('IE00B4L5Y984')).toBe('checkDigit');
        expect(isinError('US0378331006')).toBe('checkDigit');
    });
});

describe('taxRatePercent', () => {
    it('turns the fraction into a percent without float noise', () => {
        expect(taxRatePercent(0.26)).toBe(26);
        expect(taxRatePercent(0.125)).toBe(12.5);
        expect(taxRatePercent(0.0729)).toBe(7.29);
    });
});

describe('parseTaxRate', () => {
    it('reads the percent in the locale and returns the fraction', () => {
        expect(parseTaxRate('26', 'it-IT')).toEqual({ rate: 0.26 });
        expect(parseTaxRate('12,5', 'it-IT')).toEqual({ rate: 0.125 });
        expect(parseTaxRate('12.5', 'en-GB')).toEqual({ rate: 0.125 });
        expect(parseTaxRate('0', 'it-IT')).toEqual({ rate: 0 });
        expect(parseTaxRate('100', 'it-IT')).toEqual({ rate: 1 });
    });

    it('refuses empty, out-of-range and non-numeric values', () => {
        expect(parseTaxRate('', 'it-IT')).toEqual({ error: 'invalid' });
        expect(parseTaxRate('101', 'it-IT')).toEqual({ error: 'invalid' });
        expect(parseTaxRate('-1', 'it-IT')).toEqual({ error: 'invalid' });
        expect(parseTaxRate('abc', 'it-IT')).toEqual({ error: 'invalid' });
    });

    it('refuses more than 2 decimals', () => {
        expect(parseTaxRate('12,345', 'it-IT')).toEqual({ error: 'tooManyDecimals' });
    });
});

describe('addInstrumentRequest', () => {
    it('leaves the treatment out when none was picked, so the server picks it', () => {
        expect(addInstrumentRequest(' ie00b4l5y983', 0.26, null)).toEqual({ isin: 'IE00B4L5Y983', taxRate: 0.26 });
    });

    it('sends the picked treatment', () => {
        expect(addInstrumentRequest('IE00B4L5Y983', 0.26, 'OTHER')).toEqual({
            isin: 'IE00B4L5Y983',
            taxRate: 0.26,
            taxTreatment: 'OTHER',
        });
    });
});

describe('instrumentQuery', () => {
    it('takes an ISIN, blanks and case aside', () => {
        expect(instrumentQuery(' ie00 b4l5 y983 ')).toEqual({ isin: 'IE00B4L5Y983' });
    });
    it('takes a ticker, upper-cased', () => {
        expect(instrumentQuery('aapl')).toEqual({ ticker: 'AAPL' });
        expect(instrumentQuery('BRK.B')).toEqual({ ticker: 'BRK.B' });
        expect(instrumentQuery('VWCE')).toEqual({ ticker: 'VWCE' });
        expect(instrumentQuery('7203')).toEqual({ ticker: '7203' });
    });
    it('treats an ISIN-shaped text with a wrong check digit as a mistyped ISIN', () => {
        expect(instrumentQuery('IE00B4L5Y984')).toEqual({ error: 'checkDigit' });
    });
    it('refuses an empty field and what is neither', () => {
        expect(instrumentQuery('  ')).toEqual({ error: 'required' });
        expect(instrumentQuery('A/B')).toEqual({ error: 'format' });
        expect(instrumentQuery('.AAPL')).toEqual({ error: 'format' });
        expect(instrumentQuery('A'.repeat(21))).toEqual({ error: 'format' });
    });
});
