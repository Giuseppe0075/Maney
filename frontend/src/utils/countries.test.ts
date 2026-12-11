import { describe, expect, it } from 'vitest';
import { COUNTRY_CODES, countryName, countryOptions, currencyName, isCountryCode, matchesCountry } from './countries';

describe('COUNTRY_CODES', () => {
    it('lists the 249 ISO 3166-1 alpha-2 codes once each, sorted', () => {
        expect(COUNTRY_CODES).toHaveLength(249);
        expect(new Set(COUNTRY_CODES).size).toBe(249);
        expect(COUNTRY_CODES.every(code => /^[A-Z]{2}$/.test(code))).toBe(true);
        expect([...COUNTRY_CODES].sort()).toEqual(COUNTRY_CODES);
    });

    it('knows the codes of the usual ETF countries and nothing else', () => {
        for (const code of ['US', 'JP', 'GB', 'IT', 'DE', 'CN', 'TW', 'KR', 'IN', 'CH']) expect(isCountryCode(code)).toBe(true);
        for (const code of ['UK', 'EU', 'XK', 'us', '']) expect(isCountryCode(code)).toBe(false);
    });
});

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

describe('countryOptions', () => {
    it('has every code, sorted by name in the locale', () => {
        const options = countryOptions('it-IT');
        expect(options).toHaveLength(249);
        const labels = options.map(o => o.label);
        const collator = new Intl.Collator('it-IT');
        expect([...labels].sort(collator.compare)).toEqual(labels);
        expect(options.find(o => o.value === 'IT')?.label).toBe('Italia');
    });

    it('is cached per locale', () => {
        expect(countryOptions('en-GB')).toBe(countryOptions('en-GB'));
        expect(countryOptions('en-GB')).not.toBe(countryOptions('it-IT'));
    });
});

describe('matchesCountry', () => {
    const us = { value: 'US', label: 'Stati Uniti' };
    const ci = { value: 'CI', label: 'Côte d’Ivoire' };

    it('matches part of the name, ignoring case and accents', () => {
        expect(matchesCountry(us, 'uni')).toBe(true);
        expect(matchesCountry(us, 'STATI')).toBe(true);
        expect(matchesCountry(ci, 'cote')).toBe(true);
        expect(matchesCountry(us, 'francia')).toBe(false);
    });

    it('matches the exact code only', () => {
        expect(matchesCountry(us, 'us')).toBe(true);
        expect(matchesCountry(ci, 'CI')).toBe(true);
        expect(matchesCountry(us, 'u')).toBe(true); // "u" is in "Stati Uniti"
        expect(matchesCountry(ci, 'C')).toBe(true); // in the name
        expect(matchesCountry({ value: 'JP', label: 'Giappone' }, 'jx')).toBe(false);
    });

    it('matches everything on an empty search', () => {
        expect(matchesCountry(us, '  ')).toBe(true);
    });
});
