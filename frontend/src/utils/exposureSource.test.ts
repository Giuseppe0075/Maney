import { describe, expect, it } from 'vitest';
import type { InstrumentExposure } from '../types/analysis';
import {
    automaticNotCovered,
    automaticPending,
    exposureListState,
    exposureMode,
    exposureRead,
    exposureSourceStatus,
    pageHint,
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

describe('automaticPending and automaticNotCovered', () => {
    it('is pending before the first read, while there are no weights', () => {
        expect(automaticPending(exposure({ automatic: notRead }))).toBe(true);
        expect(automaticPending(exposure({ automatic: notRead, countries: weights, countriesOrigin: 'TYPED' }))).toBe(false);
        expect(automaticPending(exposure({ automatic: read }))).toBe(false);
        expect(automaticPending(exposure())).toBe(false);
    });

    it('is not covered after a read without error and without weights', () => {
        expect(automaticNotCovered(exposure({ automatic: read }))).toBe(true);
        expect(automaticNotCovered(exposure({ automatic: { ...read, error: 'HTTP 403' } }))).toBe(false);
        expect(automaticNotCovered(exposure({ automatic: read, countries: weights, countriesOrigin: 'JUSTETF' }))).toBe(false);
        expect(automaticNotCovered(exposure({ automatic: notRead }))).toBe(false);
        expect(automaticNotCovered(exposure({ source: { ...page, issuer: 'JUSTETF' } }))).toBe(false);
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

describe('pageHint', () => {
    it('recognises the English iShares page', () => {
        expect(
            pageHint(' https://www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf?switchLocale=y '),
        ).toEqual({ hint: 'ok', issuer: 'ISHARES' });
    });

    it('recognises an English iShares page under a hyphenated audience', () => {
        expect(pageHint('https://www.ishares.com/it/investitori-privati/en/products/251882/ishares-core-msci-world-ucits-etf')).toEqual({
            hint: 'ok',
            issuer: 'ISHARES',
        });
        expect(pageHint('HTTPS://WWW.ISHARES.COM/uk/individual/en/products/251882/x').hint).toBe('ok');
    });

    it('flags the translated iShares page', () => {
        expect(pageHint('https://www.ishares.com/it/investitore-privato/it/prodotti/251882/ishares-core-msci-world-ucits-etf')).toEqual({
            hint: 'localized',
            issuer: 'ISHARES',
        });
    });

    it('recognises a vanguard.co.uk page', () => {
        expect(pageHint('https://www.vanguard.co.uk/professional/product/etf/equity/9505/ftse-all-world-ucits-etf-usd-accumulating')).toEqual({
            hint: 'ok',
            issuer: 'VANGUARD',
        });
    });

    it('recognises an English Invesco page and flags a translated one', () => {
        expect(pageHint('https://www.invesco.com/uk/en/financial-products/etfs/invesco-ftse-all-world-ucits-etf-acc.html')).toEqual({
            hint: 'ok',
            issuer: 'INVESCO',
        });
        expect(pageHint('https://www.invesco.com/it/it/financial-products/etfs/invesco-ftse-all-world-ucits-etf-acc.html')).toEqual({
            hint: 'localized',
            issuer: 'INVESCO',
        });
        expect(pageHint('https://etf.invesco.com/gb/private/en/product/x').hint).toBe('otherSite');
        expect(pageHint('https://invesco.com/uk/en/financial-products/etfs/x.html').hint).toBe('otherSite');
    });

    it('recognises a justETF profile in any language and flags its other pages', () => {
        expect(pageHint('https://www.justetf.com/it/etf-profile.html?isin=IE00B4L5Y983')).toEqual({ hint: 'ok', issuer: 'JUSTETF' });
        expect(pageHint('https://www.justetf.com/en-de/etf-profile.html?tab=x&isin=IE00B4L5Y983').hint).toBe('ok');
        expect(pageHint('https://www.justetf.com/it/etf-profile.html')).toEqual({ hint: 'noIsin', issuer: 'JUSTETF' });
        expect(pageHint('https://www.justetf.com/it/search.html?query=world').hint).toBe('noIsin');
    });

    it('flags other sites, Vanguard Italy and look-alike hosts included', () => {
        expect(pageHint('https://www.vanguard.it/professionale/prodotto/etf/azionario/9505/x').hint).toBe('otherSite');
        expect(pageHint('https://justetf.com/it/etf-profile.html?isin=IE00B4L5Y983').hint).toBe('otherSite');
        expect(pageHint('https://www.ishares.com.evil.test/uk/individual/en/products/1/x').hint).toBe('otherSite');
    });

    it('flags hosts other than the exact ones the server accepts', () => {
        expect(pageHint('https://ishares.com/uk/individual/en/products/251882/x').hint).toBe('otherSite');
        expect(pageHint('https://uk.ishares.com/uk/individual/en/products/251882/x').hint).toBe('otherSite');
        expect(pageHint('https://www.ishares.com./uk/individual/en/products/251882/x').hint).toBe('otherSite');
        expect(pageHint('https://vanguard.co.uk/professional/product/etf/equity/9505/x').hint).toBe('otherSite');
        expect(pageHint('https://investor.vanguard.co.uk/professional/product/etf/equity/9505/x').hint).toBe('otherSite');
    });

    it('asks for a whole link', () => {
        expect(pageHint('').hint).toBe('empty');
        expect(pageHint('   ').hint).toBe('empty');
        expect(pageHint('www.ishares.com/uk/individual/en/products/251882/x').hint).toBe('notUrl');
        expect(pageHint('IE00B4L5Y983').hint).toBe('notUrl');
        expect(pageHint('ftp://www.ishares.com/x').hint).toBe('notUrl');
    });

    it('leaves the rest to the server', () => {
        // Too short to tell the language: the server answers with EXPOSURE_SOURCE_URL if it is wrong.
        expect(pageHint('https://www.ishares.com/uk').hint).toBe('ok');
    });
});
