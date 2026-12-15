import { describe, expect, it } from 'vitest';
import { ApiError } from '../api/client';
import { priceHistoryErrorKey, priceHistoryMessage } from './priceHistory';

describe('priceHistoryMessage', () => {
    it('reports the count and the range', () => {
        expect(priceHistoryMessage({ loaded: 250, from: '2025-12-01', to: '2026-12-14' })).toEqual({
            key: 'loaded',
            count: 250,
            from: '2025-12-01',
            to: '2026-12-14',
        });
    });

    it('names the single day when the range is one day', () => {
        expect(priceHistoryMessage({ loaded: 1, from: '2026-12-14', to: '2026-12-14' })).toEqual({
            key: 'loadedDay',
            count: 1,
            day: '2026-12-14',
        });
    });

    it('reports nothing new when no price was stored, whatever the range', () => {
        expect(priceHistoryMessage({ loaded: 0, from: null, to: null })).toEqual({ key: 'nothingNew' });
        expect(priceHistoryMessage({ loaded: 0, from: '2025-12-01', to: '2026-12-14' })).toEqual({ key: 'nothingNew' });
    });

    it('leaves the dates out when the range is missing', () => {
        expect(priceHistoryMessage({ loaded: 3, from: null, to: '2026-12-14' })).toEqual({ key: 'loadedNoRange', count: 3 });
    });
});

describe('priceHistoryErrorKey', () => {
    it('tells justETF down from a provider without history', () => {
        expect(priceHistoryErrorKey(new ApiError(503, { status: 503 }))).toBe('unreachable');
        expect(priceHistoryErrorKey(new ApiError(409, { status: 409 }))).toBe('noSource');
    });

    it('leaves the other failures to the usual handling', () => {
        expect(priceHistoryErrorKey(new ApiError(404, { status: 404 }))).toBeNull();
        expect(priceHistoryErrorKey(new ApiError(401, { status: 401 }))).toBeNull();
        expect(priceHistoryErrorKey(new TypeError('Failed to fetch'))).toBeNull();
    });
});
