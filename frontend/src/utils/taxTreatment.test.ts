import { describe, expect, it } from 'vitest';
import type { AssetClass } from '../types/investments';
import { defaultTaxTreatment, effectiveTaxTreatment } from './taxTreatment';

describe('defaultTaxTreatment', () => {
    it('treats commodities as ETCs and every other class as a fund', () => {
        expect(defaultTaxTreatment('COMMODITY')).toBe('OTHER');
        const funds: AssetClass[] = ['EQUITY', 'BOND', 'MONEY_MARKET', 'OTHER'];
        expect(funds.map(defaultTaxTreatment)).toEqual(['FUND', 'FUND', 'FUND', 'FUND']);
    });
});

describe('effectiveTaxTreatment', () => {
    it('follows the asset class until one is picked', () => {
        expect(effectiveTaxTreatment(null, 'COMMODITY')).toBe('OTHER');
        expect(effectiveTaxTreatment(null, 'EQUITY')).toBe('FUND');
    });

    it('keeps the picked one whatever the asset class', () => {
        expect(effectiveTaxTreatment('FUND', 'COMMODITY')).toBe('FUND');
        expect(effectiveTaxTreatment('OTHER', 'EQUITY')).toBe('OTHER');
    });
});
