import { describe, expect, it } from 'vitest';
import type { InstrumentExposure } from '../types/analysis';
import {
    automaticPending,
    exposureListState,
    exposureMode,
    exposureRead,
    exposureSourceStatus,
} from './exposureSource';

const exposure = (change: Partial<InstrumentExposure> = {}): InstrumentExposure => ({
    instrumentId: 1,
    updatedAt: null,
    countries: [],
    sectors: [],
    source: null,
    countriesOrigin: null,
    sectorsOrigin: null,
    justEtfUrl: null,
    automatic: null,
    ...change,
});
const page = { url: 'https://www.ishares.com/x', issuer: 'ISHARES' as const, asOf: '2026-12-10', fetchedAt: '2026-12-12T10:00:00Z', error: null };
const read = { asOf: '2026-11-30', fetchedAt: '2026-12-14T21:30:00Z', error: null };
const notRead = { asOf: null, fetchedAt: null, error: null };
const weights = [{ key: 'US', weight: 60 }];

describe('exposureMode and exposureRead', () => {
    it('is linked with a page, whatever the automatic state', () => {
        expect(exposureMode(exposure({ source: page }))).toBe('linked');
        expect(exposureRead(exposure({ source: page }))).toBe(page);
    });

    it('is automatic for an unlinked fund read from justETF', () => {
        expect(exposureMode(exposure({ automatic: read }))).toBe('automatic');
        expect(exposureRead(exposure({ automatic: read }))).toBe(read);
    });

    it('is manual otherwise', () => {
        expect(exposureMode(exposure())).toBe('manual');
        expect(exposureRead(exposure())).toBeNull();
    });
});

describe('automaticPending', () => {
    it('is pending before the first read, while there are no weights', () => {
        expect(automaticPending(exposure({ automatic: notRead }))).toBe(true);
        expect(automaticPending(exposure({ automatic: notRead, countries: weights, countriesOrigin: 'TYPED' }))).toBe(false);
        expect(automaticPending(exposure({ automatic: read }))).toBe(false);
        expect(automaticPending(exposure())).toBe(false);
    });
});

describe('exposureListState', () => {
    it('follows the origin of a list with weights', () => {
        const e = exposure({ source: page, countries: weights, countriesOrigin: 'PAGE', sectors: weights, sectorsOrigin: 'JUSTETF' });
        expect(exposureListState(e, 'countries', true)).toBe('page');
        expect(exposureListState(e, 'sectors', true)).toBe('justEtf');
        expect(exposureListState(exposure({ automatic: read, sectorsOrigin: 'TYPED' }), 'sectors', false)).toBe('typed');
    });

    it('hides an empty list the analysis does not use', () => {
        expect(exposureListState(exposure({ automatic: read }), 'sectors', false)).toBe('hidden');
    });

    it('tells a list still to be read from one justETF does not have', () => {
        expect(exposureListState(exposure({ automatic: notRead }), 'countries', true)).toBe('pending');
        expect(exposureListState(exposure({ automatic: read }), 'countries', true)).toBe('missing');
        expect(exposureListState(exposure({ source: { ...page, fetchedAt: null } }), 'sectors', true)).toBe('pending');
        expect(exposureListState(exposure({ source: page }), 'sectors', true)).toBe('missing');
    });
});

describe('exposureSourceStatus', () => {
    it('is none without a link', () => {
        expect(exposureSourceStatus(null)).toBe('none');
        expect(exposureSourceStatus(undefined)).toBe('none');
    });

    it('is linked when the last fetch worked, failing when it did not', () => {
        expect(exposureSourceStatus({ issuer: 'ISHARES', error: null })).toBe('linked');
        expect(exposureSourceStatus({ issuer: 'VANGUARD', error: 'HTTP 403' })).toBe('failing');
    });
});
