import type { ExposureIssuer, InstrumentExposureSource } from '../types/investments';

/** How an instrument's exposure is kept: typed by hand, read from a fund page, or linked but failing to read. */
export type ExposureSourceStatus = 'none' | 'linked' | 'failing';

export function exposureSourceStatus(source: InstrumentExposureSource | null | undefined): ExposureSourceStatus {
    if (!source) return 'none';
    return source.error ? 'failing' : 'linked';
}

/**
 * What a pasted fund page looks like, for a hint while typing. Only a nudge for the common slips (a partial link,
 * another site, a translated iShares or Invesco page, a justETF page that is not an ETF's profile): the server's parser decides, and the hint never blocks linking.
 */
export type PageHint = 'empty' | 'notUrl' | 'otherSite' | 'localized' | 'noIsin' | 'ok';

/** The exact hosts the server accepts (lowercased; a trailing dot or another subdomain is refused). */
const ISHARES_HOST = 'www.ishares.com';
const VANGUARD_UK_HOST = 'www.vanguard.co.uk';
const INVESCO_HOST = 'www.invesco.com';
const JUSTETF_HOST = 'www.justetf.com';
/** A justETF ETF profile, in any language: the fund is the `isin` parameter. */
const JUSTETF_PROFILE = /^\/[a-z]{2}(-[a-z]{2})?\/etf-profile\.html$/i;
/**
 * iShares pages: `/{site}/{audience}/{language}/...`, the audience possibly hyphenated (`investitori-privati`); only
 * `en` pages (`.../en/products/{id}/{slug}`) have the sector codes Maney reads.
 */
const ISHARES_LANGUAGE = /^\/[^/]+\/[^/]+\/([a-z]{2})(\/|$)/i;
/** Invesco pages: `/{site}/{language}/...`; only `en` ones are read. */
const INVESCO_LANGUAGE = /^\/[^/]+\/([a-z]{2})(\/|$)/i;

export function pageHint(text: string): { hint: PageHint; issuer: ExposureIssuer | null } {
    const trimmed = text.trim();
    if (!trimmed) return { hint: 'empty', issuer: null };
    let url: URL;
    try {
        url = new URL(trimmed);
    } catch {
        return { hint: 'notUrl', issuer: null };
    }
    if (url.protocol !== 'https:' && url.protocol !== 'http:') return { hint: 'notUrl', issuer: null };
    const host = url.hostname.toLowerCase();
    if (host === ISHARES_HOST) {
        const language = ISHARES_LANGUAGE.exec(url.pathname)?.[1]?.toLowerCase();
        return { hint: language && language !== 'en' ? 'localized' : 'ok', issuer: 'ISHARES' };
    }
    if (host === VANGUARD_UK_HOST) return { hint: 'ok', issuer: 'VANGUARD' };
    if (host === INVESCO_HOST) {
        const language = INVESCO_LANGUAGE.exec(url.pathname)?.[1]?.toLowerCase();
        return { hint: language && language !== 'en' ? 'localized' : 'ok', issuer: 'INVESCO' };
    }
    if (host === JUSTETF_HOST) {
        const isin = url.searchParams.get('isin') ?? '';
        return { hint: JUSTETF_PROFILE.test(url.pathname) && /^[a-z0-9]{12}$/i.test(isin) ? 'ok' : 'noIsin', issuer: 'JUSTETF' };
    }
    return { hint: 'otherSite', issuer: null };
}
