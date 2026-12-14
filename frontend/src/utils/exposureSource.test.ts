import { describe, expect, it } from 'vitest';
import { exposureSourceStatus, pageHint } from './exposureSource';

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
