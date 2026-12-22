/**
 * The one place for locale-aware formatting of money, numbers and dates (it-IT / en-GB, following the UI language),
 * plus parsing of decimals typed by the user. Null shows as a dash.
 */
import { useTranslation } from 'react-i18next';
import { useAmountsHidden } from './hideAmounts';

export const DASH = '—';

/**
 * A formatted figure that never wraps: the browser may break a line between a sign and a currency symbol
 * ("+" / "€1,234.56" in English), so a word joiner follows a leading sign and spaces become no-break spaces.
 */
export const keepTogether = (text: string) => text.replace(/ /g, '\u00a0').replace(/^([+\-\u2212])/, '$1\u2060');

export type AppLocale = 'it-IT' | 'en-GB';

/** The time zone times of day are shown in: the server's and the markets' (the backend's "today" is Rome's too). */
export const APP_TIME_ZONE = 'Europe/Rome';

/** The Intl locale for a UI language ("it", "en"). */
export const localeFor = (language: string | undefined): AppLocale => (language?.startsWith('en') ? 'en-GB' : 'it-IT');

type Num = number | null | undefined;

export interface Formatters {
    locale: AppLocale;
    /** Money in the given currency (EUR by default). */
    money: (value: Num, currency?: string | null) => string;
    /** Money with an explicit sign, for gains, changes and signed amounts. */
    signedMoney: (value: Num, currency?: string | null) => string;
    /** A trade's amount in euro with 2 to 4 decimals (fractional shares), optionally with an explicit sign. */
    tradeMoney: (value: Num, signed?: boolean) => string;
    /** A unit price in any currency, with up to 6 decimals (prices under 1 have them). */
    price: (value: Num, currency: string | null | undefined) => string;
    /** A percent value as the API sends it (14.7 means 14.7%), with sign. */
    signedPct: (value: Num) => string;
    /** A percent value without sign, e.g. a weight. */
    pct: (value: Num) => string;
    /** A fraction as a percent with `digits` decimals (0.1234 → 12,3 %), as the Phase 4 reports send it. */
    fraction: (value: Num, digits?: number) => string;
    /** A fraction as a percent with sign, for returns. */
    signedFraction: (value: Num) => string;
    /** An amount with two decimals and no currency symbol, for dense tables whose header names the currency. */
    amount: (value: Num) => string;
    /** Money rounded and shortened for chart axes (12.000 €, 1,2 Mln €). */
    compactMoney: (value: Num) => string;
    /** A month (yyyy-MM) as "gen 2026" / "Jan 2026". */
    month: (yearMonth: string | null | undefined) => string;
    /** A month (yyyy-MM) for chart axes: "gen 26" / "Jan 26". */
    monthShort: (yearMonth: string) => string;
    /** A plain number with up to `maxDigits` decimals (quantities: 8). */
    number: (value: Num, maxDigits?: number) => string;
    quantity: (value: Num) => string;
    /** An ISO date (yyyy-mm-dd) as dd/mm/yyyy. */
    date: (iso: string | null | undefined) => string;
    /** An ISO date as a day heading, e.g. "lunedì 3 marzo 2026". */
    day: (iso: string) => string;
    /** An ISO date as day and short month for chart axes: "11 dic" / "11 Dec". */
    dayShort: (iso: string) => string;
    /** An ISO date as weekday, day and month without the year: "venerdì 12 dicembre" / "Friday 12 December". */
    weekdayDayMonth: (iso: string) => string;
    /** The time of day of a timestamp (ISO or epoch ms) in {@link APP_TIME_ZONE}, 24-hour: "09:05". */
    time: (timestamp: string | number | null | undefined) => string;
    /** A timestamp with date and time. */
    dateTime: (timestamp: string | null | undefined) => string;
    /** How long ago a timestamp was ("3 minuti fa", "3 minutes ago"), relative to `now` (ms). */
    age: (timestamp: string | null | undefined, now: number) => string;
    /** A number as an editable string with the locale's decimal separator. */
    toInput: (value: Num) => string;
    /**
     * Money as an editable string, grouped with two decimals in the locale's form ("2.150,00" / "2,150.00"), for
     * pre-filling amount fields; parseDecimal reads it back. Empty for null.
     */
    moneyInput: (value: Num) => string;
    /** A number with an explicit sign and up to `maxDigits` decimals, e.g. percentage points (+3,25). */
    signedNumber: (value: Num, maxDigits?: number) => string;
    /** A weekday name, 1 = Monday … 7 = Sunday (ISO): "lunedì" / "Monday". */
    weekday: (isoDay: number) => string;
    /** A day of a month without year: "27 dicembre" / "27 December" (29 February included). */
    dayMonth: (month: number, day: number) => string;
    /** A month's name, 1 = January: "dicembre" / "December". */
    monthName: (month: number) => string;
}

const cache = new Map<string, Formatters>();

// No I, O, 0 or 1, which read alike.
const LETTERS = 'ABCDEFGHJKLMNPQRSTUVWXYZ';
const CHARS = `${LETTERS}23456789`;

/**
 * What an amount shows while amounts are hidden: 2 to 4 capital letters and digits that look encrypted, with at
 * least one letter so that it can't pass for a real amount. They come from the value and the salt, so they stay
 * the same across re-renders (no flicker while a chart is hovered), and their length has nothing to do with the
 * amount's size.
 */
export function scramble(value: number, salt = ''): string {
    let h = 0x811c9dc5;
    for (const ch of `${salt}:${value}`) h = Math.imul(h ^ ch.charCodeAt(0), 0x01000193);
    const next = () => {
        h ^= h << 13;
        h ^= h >>> 17;
        h ^= h << 5;
        return h >>> 0;
    };
    next();
    const chars = Array.from({ length: 2 + (next() % 3) }, () => CHARS[next() % CHARS.length]);
    if (!chars.some(ch => LETTERS.includes(ch))) chars[next() % chars.length] = LETTERS[next() % LETTERS.length];
    return chars.join('');
}

function create(locale: AppLocale): Formatters {
    const numberFormats = new Map<string, { format: (value: number) => string }>();
    // Every number this module formats goes through here, so none of them can wrap (see keepTogether).
    const nf = (key: string, options: Intl.NumberFormatOptions) => {
        let format = numberFormats.get(key);
        if (!format) {
            // true means "always" (Intl.NumberFormat v3): Italian would otherwise print 1234,56 but 12.345,67.
            const intl = new Intl.NumberFormat(locale, { useGrouping: true, ...options });
            format = { format: (value: number) => keepTogether(intl.format(value)) };
            numberFormats.set(key, format);
        }
        return format;
    };
    const currencyFormat = (currency: string, signed: boolean) =>
        nf(`c:${currency}:${signed}`, {
            style: 'currency',
            currency,
            signDisplay: signed ? 'exceptZero' : 'auto',
        });
    const shortDate = new Intl.DateTimeFormat(locale, { day: '2-digit', month: '2-digit', year: 'numeric' });
    const dayFormat = new Intl.DateTimeFormat(locale, {
        weekday: 'long',
        day: 'numeric',
        month: 'long',
        year: 'numeric',
    });
    const dateTimeFormat = new Intl.DateTimeFormat(locale, { dateStyle: 'short', timeStyle: 'short' });
    const relative = new Intl.RelativeTimeFormat(locale, { numeric: 'auto' });
    const decimalSeparator = locale === 'it-IT' ? ',' : '.';
    const fromIso = (iso: string) => new Date(`${iso}T00:00:00`);
    const monthFormat = new Intl.DateTimeFormat(locale, { month: 'short', year: 'numeric' });
    const monthShortFormat = new Intl.DateTimeFormat(locale, { month: 'short', year: '2-digit' });
    const fromMonth = (yearMonth: string) => fromIso(`${yearMonth}-01`);
    const weekdayFormat = new Intl.DateTimeFormat(locale, { weekday: 'long' });
    const dayMonthFormat = new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'long' });
    const monthNameFormat = new Intl.DateTimeFormat(locale, { month: 'long' });
    const dayShortFormat = new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'short' });
    const weekdayDayMonthFormat = new Intl.DateTimeFormat(locale, { weekday: 'long', day: 'numeric', month: 'long' });
    const timeFormat = new Intl.DateTimeFormat(locale, {
        hour: '2-digit',
        minute: '2-digit',
        hourCycle: 'h23',
        timeZone: APP_TIME_ZONE,
    });

    return {
        locale,
        money: (value, currency) => (value == null ? DASH : currencyFormat(currency ?? 'EUR', false).format(value)),
        signedMoney: (value, currency) =>
            value == null ? DASH : currencyFormat(currency ?? 'EUR', true).format(value),
        tradeMoney: (value, signed = false) =>
            value == null
                ? DASH
                : nf(`t:${signed}`, {
                      style: 'currency',
                      currency: 'EUR',
                      minimumFractionDigits: 2,
                      maximumFractionDigits: TRADE_AMOUNT_DECIMALS,
                      signDisplay: signed ? 'exceptZero' : 'auto',
                  }).format(value),
        price: (value, currency) =>
            value == null
                ? DASH
                : nf(`p:${currency ?? 'EUR'}`, {
                      style: 'currency',
                      currency: currency ?? 'EUR',
                      minimumFractionDigits: 2,
                      maximumFractionDigits: 6,
                  }).format(value),
        signedPct: value =>
            value == null
                ? DASH
                : nf('sp', {
                      style: 'percent',
                      minimumFractionDigits: 2,
                      maximumFractionDigits: 2,
                      signDisplay: 'exceptZero',
                  }).format(value / 100),
        pct: value => (value == null ? DASH : nf('pct', { style: 'percent', maximumFractionDigits: 2 }).format(value / 100)),
        fraction: (value, digits = 1) =>
            value == null
                ? DASH
                : nf(`fr:${digits}`, {
                      style: 'percent',
                      minimumFractionDigits: digits,
                      maximumFractionDigits: digits,
                  }).format(value),
        signedFraction: value =>
            value == null
                ? DASH
                : nf('sfr', {
                      style: 'percent',
                      minimumFractionDigits: 2,
                      maximumFractionDigits: 2,
                      signDisplay: 'exceptZero',
                  }).format(value),
        amount: value =>
            value == null ? DASH : nf('amt', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(value),
        compactMoney: value =>
            value == null
                ? DASH
                : nf('cm', {
                      style: 'currency',
                      currency: 'EUR',
                      notation: 'compact',
                      maximumFractionDigits: 1,
                  }).format(value),
        month: yearMonth => (yearMonth ? monthFormat.format(fromMonth(yearMonth)) : DASH),
        monthShort: yearMonth => monthShortFormat.format(fromMonth(yearMonth)),
        number: (value, maxDigits = 2) =>
            value == null ? DASH : nf(`n:${maxDigits}`, { maximumFractionDigits: maxDigits }).format(value),
        quantity: value => (value == null ? DASH : nf('q', { maximumFractionDigits: 8 }).format(value)),
        date: iso => (iso ? shortDate.format(fromIso(iso)) : DASH),
        day: iso => dayFormat.format(fromIso(iso)),
        dayShort: iso => dayShortFormat.format(fromIso(iso)),
        weekdayDayMonth: iso => weekdayDayMonthFormat.format(fromIso(iso)),
        time: timestamp => {
            if (timestamp == null || timestamp === '') return DASH;
            const value = new Date(timestamp);
            return Number.isNaN(value.getTime()) ? DASH : timeFormat.format(value);
        },
        dateTime: timestamp => {
            if (!timestamp) return DASH;
            const value = new Date(timestamp);
            return Number.isNaN(value.getTime()) ? DASH : dateTimeFormat.format(value);
        },
        age: (timestamp, now) => {
            if (!timestamp) return DASH;
            const then = new Date(timestamp).getTime();
            if (Number.isNaN(then)) return DASH;
            const minutes = Math.max(0, Math.floor((now - then) / 60_000));
            if (minutes < 60) return relative.format(-minutes, 'minute');
            const hours = Math.floor(minutes / 60);
            if (hours < 24) return relative.format(-hours, 'hour');
            return relative.format(-Math.floor(hours / 24), 'day');
        },
        toInput: value => (value == null ? '' : String(value).replace('.', decimalSeparator)),
        moneyInput: value =>
            value == null ? '' : nf('amt', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(value),
        signedNumber: (value, maxDigits = 2) =>
            value == null
                ? DASH
                : nf(`sn:${maxDigits}`, { maximumFractionDigits: maxDigits, signDisplay: 'exceptZero' }).format(value),
        // 2024-01-01 was a Monday, and 2024 is a leap year (29 February exists).
        weekday: isoDay => weekdayFormat.format(new Date(2024, 0, isoDay)),
        dayMonth: (month, day) => dayMonthFormat.format(new Date(2024, month - 1, day)),
        monthName: month => monthNameFormat.format(new Date(2024, month - 1, 1)),
    };
}

/**
 * The same formatters with every amount of money, and every quantity held (quantity times price is an amount),
 * replaced by {@link scramble}d letters. The currency symbol and the sign stay, so a gain still reads as a gain; percentages,
 * prices and dates stay too: they don't say how much someone has. Edit fields keep the real value.
 */
// Noise, so that the codes say nothing on their own: a random seed per page load (a code learnt today, say the one for
// zero, means nothing tomorrow), and a count of how many times the same amount was shown in this round of rendering,
// so that two equal amounts on screen get different codes. The count starts again once the round is over (the next
// task), so a page that renders again gets the same codes and nothing flickers; the k-th equal amount keeps its code.
const SEED = Math.floor(Math.random() * 2 ** 32).toString(36);
const shownThisRound = new Map<string, number>();
let roundEnding = false;

function occurrence(key: string): number {
    if (!roundEnding) {
        roundEnding = true;
        setTimeout(() => {
            shownThisRound.clear();
            roundEnding = false;
        }, 0);
    }
    const n = shownThisRound.get(key) ?? 0;
    shownThisRound.set(key, n + 1);
    return n;
}

function hide(shown: Formatters): Formatters {
    const code = (value: number, kind: string) => {
        const salt = `${kind}:${SEED}`;
        return scramble(Math.abs(value), `${salt}:${occurrence(`${salt}:${Math.abs(value)}`)}`);
    };
    // Formatting one unit of the same sign keeps the symbol where the locale puts it ("K7Q €", "€K7Q").
    const masked =
        (kind: string, format: (value: number | null | undefined) => string) => (value: number | null | undefined) =>
            value == null
                ? format(value)
                : format(Math.sign(value)).replace(/\d(?:[\d.,\u00a0\u202f']*\d)?/, code(value, kind));
    return {
        ...shown,
        money: (value, currency) => masked('m', v => shown.money(v, currency))(value),
        signedMoney: (value, currency) => masked('m', v => shown.signedMoney(v, currency))(value),
        tradeMoney: (value, signed) => masked('m', v => shown.tradeMoney(v, signed))(value),
        amount: masked('m', shown.amount),
        compactMoney: masked('c', shown.compactMoney),
        quantity: masked('q', shown.quantity),
    };
}

export function formatters(locale: AppLocale, hideAmounts = false): Formatters {
    const key = `${locale}:${hideAmounts}`;
    let result = cache.get(key);
    if (!result) {
        result = hideAmounts ? hide(formatters(locale)) : create(locale);
        cache.set(key, result);
    }
    return result;
}

/** Formatters for the active UI language; components re-render when it changes or when amounts are hidden. */
export function useFormat(): Formatters {
    const { i18n } = useTranslation();
    return formatters(localeFor(i18n.resolvedLanguage ?? i18n.language), useAmountsHidden());
}

/** The text class of a gain (positive) or a loss (negative); undefined for zero or null. */
export const tone = (value: Num): 'text-up' | 'text-down' | undefined =>
    value == null || value === 0 ? undefined : value > 0 ? 'text-up' : 'text-down';

const pad = (n: number) => String(n).padStart(2, '0');

/** A local date as yyyy-mm-dd. */
export const isoDate = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;

const zoneParts = new Intl.DateTimeFormat('en-GB', {
    timeZone: APP_TIME_ZONE,
    hourCycle: 'h23',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
});

/** How far {@link APP_TIME_ZONE}'s wall clock is ahead of UTC at an instant (epoch ms), in ms: 3_600_000 in winter. */
export function appTimeZoneOffset(ms: number): number {
    const parts = Object.fromEntries(zoneParts.formatToParts(new Date(ms)).map(part => [part.type, Number(part.value)]));
    const wall = Date.UTC(parts.year, parts.month - 1, parts.day, parts.hour, parts.minute, parts.second);
    return wall - Math.floor(ms / 1000) * 1000;
}

/** Today in local time as yyyy-mm-dd. Impure: call it in effects, handlers or lazy state initialisers. */
export const today = () => isoDate(new Date());

/** An ISO date moved by `days` (negative: back). */
export function addDays(iso: string, days: number): string {
    const d = new Date(`${iso}T00:00:00`);
    d.setDate(d.getDate() + days);
    return isoDate(d);
}

/** First day of the month of an ISO date, moved by `months`. */
export function monthStart(iso: string, months = 0): string {
    const d = new Date(`${iso}T00:00:00`);
    return isoDate(new Date(d.getFullYear(), d.getMonth() + months, 1));
}

/** Last day of the month of an ISO date. */
export function monthEnd(iso: string): string {
    const d = new Date(`${iso}T00:00:00`);
    return isoDate(new Date(d.getFullYear(), d.getMonth() + 1, 0));
}

/** Decimals the API accepts: money (amounts, fees, balances), trade quantities, percentages (tax rate). */
export const MONEY_DECIMALS = 2;
export const QUANTITY_DECIMALS = 8;
/** A trade's amount, fees and taxes: brokers show fractional-share amounts with up to 4 decimals. */
export const TRADE_AMOUNT_DECIMALS = 4;
export const PERCENT_DECIMALS = 2;

/** The month (yyyy-MM) of an ISO date. */
export const monthOf = (iso: string) => iso.slice(0, 7);

/** A day of a month (yyyy-MM) as an ISO date. */
export const dayOfMonth = (yearMonth: string, day: number) => `${yearMonth}-${pad(day)}`;

/** A month (yyyy-MM) moved by `months` (negative: back). */
export function addMonths(yearMonth: string, months: number): string {
    const [year, month] = yearMonth.split('-').map(Number);
    const d = new Date(year, month - 1 + months, 1);
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}`;
}

/** A number typed by the user, or why it can't be one. Empty input is `{ value: null, error: null }`. */
export type DecimalInput =
    | { value: number; error: null }
    | { value: null; error: null }
    | { value: null; error: 'invalid' | 'tooManyDecimals' };

/** Thousands groups after the first: "1.234.567" with sep "." (1 to 3 leading digits, then groups of exactly 3). */
const grouped = (integer: string, sep: string) => {
    const groups = integer.split(sep);
    return /^[1-9]\d{0,2}$/.test(groups[0]) && groups.slice(1).every(g => /^\d{3}$/.test(g));
};

/**
 * Reads a decimal typed in the active locale, refusing what it can't read without guessing, so a typo is an error
 * rather than an amount off by a factor of 1000:
 *
 * - Both separators ("1.234,56", "1,234.56"): the last one is the decimal separator; the other must group by 3.
 * - One separator repeated ("1.000.000" in Italian): thousands, if it is the locale's grouping separator and groups
 *   by 3; otherwise invalid.
 * - One separator once: thousands only if it is the locale's grouping separator ("." in it-IT, "," in en-GB), exactly
 *   3 digits follow and the integer part doesn't start with 0 ("1.000" is 1000 in Italian, "1,000" in English);
 *   otherwise it is the decimal separator ("12,50", "12.5", "0.125").
 *
 * Decimals are counted on the text, then checked against `maxDecimals`. Spaces, apostrophes and a Unicode minus are
 * accepted. Negative numbers parse; callers that need a positive value check the sign.
 */
export function parseDecimal(text: string, locale: AppLocale, maxDecimals: number): DecimalInput {
    const compact = text.trim().replace(/[\s'\u00a0\u202f\u2060]/g, '').replace(/^\u2212/, '-');
    if (compact === '') return { value: null, error: null };
    const negative = compact.startsWith('-');
    const body = negative ? compact.slice(1) : compact;
    const invalid = { value: null, error: 'invalid' } as const;
    if (!/^[\d.,]+$/.test(body) || !/\d/.test(body)) return invalid;

    const groupSep = locale === 'it-IT' ? '.' : ',';
    const commas = body.split(',').length - 1;
    const dots = body.split('.').length - 1;
    let integer: string;
    let decimals: string;
    if (commas > 0 && dots > 0) {
        const decimalSep = body.lastIndexOf(',') > body.lastIndexOf('.') ? ',' : '.';
        const thousandsSep = decimalSep === ',' ? '.' : ',';
        const at = body.lastIndexOf(decimalSep);
        integer = body.slice(0, at);
        decimals = body.slice(at + 1);
        if (body.indexOf(decimalSep) !== at || !grouped(integer, thousandsSep)) return invalid;
        integer = integer.split(thousandsSep).join('');
    } else if (commas + dots === 0) {
        integer = body;
        decimals = '';
    } else {
        const sep = commas > 0 ? ',' : '.';
        const count = commas + dots;
        const at = body.indexOf(sep);
        const thousands = sep === groupSep && grouped(body, sep) && (count > 1 || body.length - at - 1 === 3);
        if (thousands) {
            integer = body.split(sep).join('');
            decimals = '';
        } else if (count > 1) {
            return invalid;
        } else {
            integer = body.slice(0, at);
            decimals = body.slice(at + 1);
        }
    }
    if (!/^\d*$/.test(integer) || !/^\d*$/.test(decimals) || integer + decimals === '') return invalid;
    if (decimals.length > maxDecimals) return { value: null, error: 'tooManyDecimals' };
    const value = Number(`${negative ? '-' : ''}${integer || '0'}.${decimals || '0'}`);
    return Number.isFinite(value) ? { value, error: null } : invalid;
}
