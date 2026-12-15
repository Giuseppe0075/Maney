import { describe, expect, it } from 'vitest';
import { countryName, currencyName } from './countries';

describe('countryName', () => {
    it('names a country in the UI language', () => {
        expect(countryName('US', 'it-IT')).toBe('Stati Uniti');
        expect(countryName('US', 'en-GB')).toBe('United States');
        expect(countryName('DE', 'it-IT')).toBe('Germania');
        expect(countryName('jp', 'en-GB')).toBe('Japan');
    });

    it('falls back to the code when there is no name', () => {
        expect(countryName('AA', 'it-IT')).toBe('AA');
        expect(countryName('OTHER', 'en-GB')).toBe('OTHER');
    });
});

describe('currencyName', () => {
    it('names a currency, or keeps the code', () => {
        expect(currencyName('EUR', 'en-GB')).toBe('Euro');
        expect(currencyName('USD', 'en-GB')).toBe('US Dollar');
        expect(currencyName('OTHER', 'it-IT')).toBe('OTHER');
    });
});
