import type { InstrumentExposure } from '../types/analysis';
import type { InstrumentExposureSource } from '../types/investments';

/** How an instrument's exposure is read: no fund page, read from a fund page, or a fund page failing to read. */
export type ExposureSourceStatus = 'none' | 'linked' | 'failing';

export function exposureSourceStatus(source: InstrumentExposureSource | null | undefined): ExposureSourceStatus {
    if (!source) return 'none';
    return source.error ? 'failing' : 'linked';
}

/**
 * How the exposure details show an instrument: read from the issuer's fund page, read from justETF by ISIN (an equity or
 * bond fund without a page), or with no automatic source (any other instrument).
 */
export type ExposureMode = 'linked' | 'automatic' | 'manual';

type ModeFields = Pick<InstrumentExposure, 'source' | 'automatic'>;

export function exposureMode(exposure: ModeFields): ExposureMode {
    if (exposure.source) return 'linked';
    return exposure.automatic ? 'automatic' : 'manual';
}

/** The last read of the weights, from the issuer's page or from justETF; null without an automatic source. */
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

export type ExposureList = 'countries' | 'sectors';

/**
 * What the details say about one list of an instrument read from a page or from justETF: read from the page, from
 * justETF, typed by hand (before instruments became server-managed), still to be read (no attempt since it was cleared), missing (read, but nobody has it), or nothing to say (an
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
