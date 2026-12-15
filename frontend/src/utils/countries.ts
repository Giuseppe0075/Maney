/**
 * Country and currency names for the exposure details and the breakdowns, from the browser's Intl data in the UI
 * language, so no list of names lives in the i18n files.
 */
import type { AppLocale } from './format';

type NameKind = 'region' | 'currency';

const displayNames = new Map<string, Intl.DisplayNames | null>();

function names(locale: AppLocale, type: NameKind): Intl.DisplayNames | null {
    const cacheKey = `${locale}:${type}`;
    if (!displayNames.has(cacheKey)) {
        let value: Intl.DisplayNames | null = null;
        try {
            value = new Intl.DisplayNames([locale], { type, fallback: 'none' });
        } catch {
            // An old browser without Intl.DisplayNames: codes are shown instead of names.
        }
        displayNames.set(cacheKey, value);
    }
    return displayNames.get(cacheKey) ?? null;
}

function nameOf(code: string, locale: AppLocale, type: NameKind): string {
    try {
        return names(locale, type)?.of(code) ?? code;
    } catch {
        return code; // a malformed code throws a RangeError
    }
}

/** A country's name in the UI language ("Stati Uniti", "United States"); the code itself when unknown. */
export const countryName = (code: string, locale: AppLocale) => nameOf(code.toUpperCase(), locale, 'region');

/** A currency's name in the UI language ("dollaro statunitense", "US Dollar"); the code itself when unknown. */
export const currencyName = (code: string, locale: AppLocale) => nameOf(code.toUpperCase(), locale, 'currency');
