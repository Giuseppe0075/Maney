import { describe, expect, it } from 'vitest';
import { formatIban, isValidIban, normalizeIban } from './iban';

describe('normalizeIban', () => {
    it('removes spaces and upper-cases', () => {
        expect(normalizeIban(' it60 x054 2811\t1010 0000 0123 456 ')).toBe('IT60X0542811101000000123456');
    });

    it('turns a blank value into null', () => {
        expect(normalizeIban('')).toBeNull();
        expect(normalizeIban('   ')).toBeNull();
    });
});

describe('isValidIban', () => {
    it('accepts IBANs of different countries', () => {
        expect(isValidIban('IT60X0542811101000000123456')).toBe(true);
        expect(isValidIban('DE89370400440532013000')).toBe(true);
        expect(isValidIban('NO9386011117947')).toBe(true);
    });

    it('refuses wrong shapes', () => {
        expect(isValidIban('1T60X0542811101000000123456')).toBe(false);
        expect(isValidIban('ITX0X0542811101000000123456')).toBe(false);
        expect(isValidIban('IT60X05428')).toBe(false);
        expect(isValidIban('IT60X0542811101000000123456789012345')).toBe(false);
        expect(isValidIban('IT60 X054 2811 1010 0000 0123 456')).toBe(false);
        expect(isValidIban('it60x0542811101000000123456')).toBe(false);
    });
});

describe('formatIban', () => {
    it('groups by four', () => {
        expect(formatIban('IT60X0542811101000000123456')).toBe('IT60 X054 2811 1010 0000 0123 456');
        expect(formatIban('DE89370400440532013000')).toBe('DE89 3704 0044 0532 0130 00');
    });

    it('leaves no trailing space on a multiple of four', () => {
        expect(formatIban('NL91ABNA0417164300')).toBe('NL91 ABNA 0417 1643 00');
        expect(formatIban('AB12CDEFGHIJKLMN')).toBe('AB12 CDEF GHIJ KLMN');
    });
});
