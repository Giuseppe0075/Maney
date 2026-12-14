import { describe, expect, it } from 'vitest';
import { defaultFormatValue, mappingValue, NEW_MAPPING, parseFormatValue, presetValue } from './bankFormat';

describe('parseFormatValue', () => {
    it('reads the built-in formats', () => {
        expect(parseFormatValue(presetValue('AUTO'))).toEqual({ kind: 'preset', preset: 'AUTO' });
        expect(parseFormatValue(presetValue('REVOLUT'))).toEqual({ kind: 'preset', preset: 'REVOLUT' });
        expect(parseFormatValue(presetValue('REVOLUT_REPORT'))).toEqual({ kind: 'preset', preset: 'REVOLUT_REPORT' });
        expect(parseFormatValue(presetValue('TRADE_REPUBLIC'))).toEqual({ kind: 'preset', preset: 'TRADE_REPUBLIC' });
    });

    it('reads saved and new mappings', () => {
        expect(parseFormatValue(mappingValue(42))).toEqual({ kind: 'mapping', mappingId: 42 });
        expect(parseFormatValue(NEW_MAPPING)).toEqual({ kind: 'new' });
    });

    it('refuses what the page never offers', () => {
        // GENERIC needs a saved mapping, so it is not a built-in choice.
        expect(parseFormatValue('preset:GENERIC')).toBeNull();
        expect(parseFormatValue('preset:revolut')).toBeNull();
        expect(parseFormatValue('mapping:')).toBeNull();
        expect(parseFormatValue('mapping:1x')).toBeNull();
        expect(parseFormatValue('')).toBeNull();
    });
});

describe('defaultFormatValue', () => {
    it("prefers the account's own mapping", () => {
        expect(defaultFormatValue(7)).toBe('mapping:7');
    });

    it('falls back to Automatic', () => {
        expect(defaultFormatValue(undefined)).toBe('preset:AUTO');
        expect(defaultFormatValue(null)).toBe('preset:AUTO');
    });
});
