/**
 * Country and currency names for the exposure editor and the breakdowns, from the browser's Intl data in the UI
 * language, so no list of names lives in the i18n files.
 */
import type { AppLocale } from './format';

/** Every officially assigned ISO 3166-1 alpha-2 code (249), as the backend accepts them. */
export const COUNTRY_CODES: readonly string[] = [
    'AD', 'AE', 'AF', 'AG', 'AI', 'AL', 'AM', 'AO', 'AQ', 'AR', 'AS', 'AT', 'AU', 'AW', 'AX', 'AZ',
    'BA', 'BB', 'BD', 'BE', 'BF', 'BG', 'BH', 'BI', 'BJ', 'BL', 'BM', 'BN', 'BO', 'BQ', 'BR', 'BS', 'BT', 'BV', 'BW', 'BY', 'BZ',
    'CA', 'CC', 'CD', 'CF', 'CG', 'CH', 'CI', 'CK', 'CL', 'CM', 'CN', 'CO', 'CR', 'CU', 'CV', 'CW', 'CX', 'CY', 'CZ',
    'DE', 'DJ', 'DK', 'DM', 'DO', 'DZ',
    'EC', 'EE', 'EG', 'EH', 'ER', 'ES', 'ET',
    'FI', 'FJ', 'FK', 'FM', 'FO', 'FR',
    'GA', 'GB', 'GD', 'GE', 'GF', 'GG', 'GH', 'GI', 'GL', 'GM', 'GN', 'GP', 'GQ', 'GR', 'GS', 'GT', 'GU', 'GW', 'GY',
    'HK', 'HM', 'HN', 'HR', 'HT', 'HU',
    'ID', 'IE', 'IL', 'IM', 'IN', 'IO', 'IQ', 'IR', 'IS', 'IT',
    'JE', 'JM', 'JO', 'JP',
    'KE', 'KG', 'KH', 'KI', 'KM', 'KN', 'KP', 'KR', 'KW', 'KY', 'KZ',
    'LA', 'LB', 'LC', 'LI', 'LK', 'LR', 'LS', 'LT', 'LU', 'LV', 'LY',
    'MA', 'MC', 'MD', 'ME', 'MF', 'MG', 'MH', 'MK', 'ML', 'MM', 'MN', 'MO', 'MP', 'MQ', 'MR', 'MS', 'MT', 'MU', 'MV', 'MW', 'MX', 'MY', 'MZ',
    'NA', 'NC', 'NE', 'NF', 'NG', 'NI', 'NL', 'NO', 'NP', 'NR', 'NU', 'NZ',
    'OM',
    'PA', 'PE', 'PF', 'PG', 'PH', 'PK', 'PL', 'PM', 'PN', 'PR', 'PS', 'PT', 'PW', 'PY',
    'QA',
    'RE', 'RO', 'RS', 'RU', 'RW',
    'SA', 'SB', 'SC', 'SD', 'SE', 'SG', 'SH', 'SI', 'SJ', 'SK', 'SL', 'SM', 'SN', 'SO', 'SR', 'SS', 'ST', 'SV', 'SX', 'SY', 'SZ',
    'TC', 'TD', 'TF', 'TG', 'TH', 'TJ', 'TK', 'TL', 'TM', 'TN', 'TO', 'TR', 'TT', 'TV', 'TW', 'TZ',
    'UA', 'UG', 'UM', 'US', 'UY', 'UZ',
    'VA', 'VC', 'VE', 'VG', 'VI', 'VN', 'VU',
    'WF', 'WS',
    'YE', 'YT',
    'ZA', 'ZM', 'ZW',
];

const COUNTRY_SET = new Set(COUNTRY_CODES);

export const isCountryCode = (code: string) => COUNTRY_SET.has(code);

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

export interface CountryOption {
    value: string;
    label: string;
}

const optionCache = new Map<AppLocale, CountryOption[]>();

/** Every country as a select option, sorted by name in the UI language. */
export function countryOptions(locale: AppLocale): CountryOption[] {
    let options = optionCache.get(locale);
    if (!options) {
        const collator = new Intl.Collator(locale);
        options = COUNTRY_CODES.map(value => ({ value, label: countryName(value, locale) })).sort((a, b) =>
            collator.compare(a.label, b.label),
        );
        optionCache.set(locale, options);
    }
    return options;
}

/** Lower case without accents, so "cote" finds "Côte d’Ivoire". */
const fold = (text: string) =>
    text
        .normalize('NFD')
        .replace(/\p{M}/gu, '')
        .toLowerCase();

/** Whether a country option matches what was typed: part of its name, or its exact code ("us", "GB"). */
export function matchesCountry(option: CountryOption, search: string): boolean {
    const query = fold(search.trim());
    if (query === '') return true;
    return fold(option.label).includes(query) || option.value.toLowerCase() === query;
}
