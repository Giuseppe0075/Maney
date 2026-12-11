/** How a quote's `source` is shown: an i18n key under `instruments.sources` and its values, or the raw code. */
export type SourceKey = 'google' | 'tradegate' | 'xetra' | 'frankfurt';

export interface SourceLabel {
    key: SourceKey | null;
    values: Record<string, string>;
    raw: string;
}

/** Deutsche Börse venues (MIC codes) that the backend stores as the source of its quotes. */
const VENUES: Record<string, SourceKey | undefined> = { XGAT: 'tradegate', XETR: 'xetra', XFRA: 'frankfurt' };

/** `GOOGLE:AMS` → Google Finance on Amsterdam; `XGAT` → Tradegate; anything else stays as it is. */
export function priceSource(source: string): SourceLabel {
    const google = /^GOOGLE:(.+)$/.exec(source);
    if (google) return { key: 'google', values: { exchange: google[1] }, raw: source };
    const venue = VENUES[source];
    return venue ? { key: venue, values: {}, raw: source } : { key: null, values: {}, raw: source };
}
