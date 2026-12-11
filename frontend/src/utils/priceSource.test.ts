import { describe, expect, it } from 'vitest';
import { priceSource } from './priceSource';

describe('priceSource', () => {
    it('names Google Finance with its exchange', () => {
        expect(priceSource('GOOGLE:AMS')).toEqual({ key: 'google', values: { exchange: 'AMS' }, raw: 'GOOGLE:AMS' });
    });

    it('names the Deutsche Börse venues', () => {
        expect(priceSource('XGAT').key).toBe('tradegate');
        expect(priceSource('XETR').key).toBe('xetra');
        expect(priceSource('XFRA').key).toBe('frankfurt');
    });

    it('keeps an unknown source as it is', () => {
        expect(priceSource('QA')).toEqual({ key: null, values: {}, raw: 'QA' });
    });
});
