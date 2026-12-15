import type { InstrumentExposure } from '../types/analysis';
import type { ExposureIssuer, InstrumentExposureSource } from '../types/investments';

/** How an instrument's exposure is kept: typed by hand, read from a fund page, or linked but failing to read. */
export type ExposureSourceStatus = 'none' | 'linked' | 'failing';

export function exposureSourceStatus(source: InstrumentExposureSource | null | undefined): ExposureSourceStatus {
    if (!source) return 'none';
    return source.error ? 'failing' : 'linked';
}

/**
 * How the exposure editor shows an instrument: linked to a fund page, read from justETF by ISIN (an unlinked equity or
 * bond fund), or typed by hand (any other unlinked instrument).
 */
export type ExposureMode = 'linked' | 'automatic' | 'manual';

type ModeFields = Pick<InstrumentExposure, 'source' | 'automatic'>;

export function exposureMode(exposure: ModeFields): ExposureMode {
    if (exposure.source) return 'linked';
    return exposure.automatic ? 'automatic' : 'manual';
}

/** The last read of the weights, from the linked page or from justETF; null when they are typed by hand. */
export interface ExposureRead {
    asOf: string | null;
    fetchedAt: string | null;
    error: string | null;
}

export function exposureRead(exposure: ModeFields): ExposureRead | null {
    return exposure.source ?? exposure.automatic ?? null;
}

type ListFields = ModeFields & Pick<InstrumentExposure, 'countries' | 'sectors' | 'countriesOrigin' | 'sectorsOrigin'>;

/** An unlinked equity or bond fund that justETF has not been asked about yet, and has no weights. */
export function automaticPending(exposure: ListFields): boolean {
    return (
        exposure.source == null &&
        exposure.automatic != null &&
        exposure.automatic.fetchedAt == null &&
        exposure.countries.length === 0 &&
        exposure.sectors.length === 0
    );
}

/** justETF was read without an error but has no weights for an unlinked fund (it does not cover it). */
export function automaticNotCovered(exposure: ListFields): boolean {
    return (
        exposure.source == null &&
        exposure.automatic != null &&
        exposure.automatic.fetchedAt != null &&
        exposure.automatic.error == null &&
        exposure.countries.length === 0 &&
        exposure.sectors.length === 0
    );
}

export type ExposureList = 'countries' | 'sectors';

/**
 * What the editor says about one list of a linked or automatic instrument: read from the page, from justETF, typed by
 * hand, still to be read (no attempt since it was cleared), missing (read, but nobody has it), or nothing to say (an
 * empty list the analysis doesn't use, like a bond fund's sectors).
 */
export type ExposureListState = 'page' | 'justEtf' | 'typed' | 'pending' | 'missing' | 'hidden';

/** `used`: whether the analysis uses this list (sectors only for equity funds). */
export function exposureListState(exposure: ListFields, list: ExposureList, used: boolean): ExposureListState {
    const origin = list === 'countries' ? exposure.countriesOrigin : exposure.sectorsOrigin;
    if (origin === 'PAGE') return 'page';
    if (origin === 'JUSTETF') return 'justEtf';
    if (origin === 'TYPED') return 'typed';
    if (!used) return 'hidden';
    const read = exposureRead(exposure);
    if (read == null) return 'missing';
    return read.fetchedAt == null ? 'pending' : 'missing';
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
