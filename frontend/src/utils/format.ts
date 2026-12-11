/**
 * The one place for locale-aware formatting of money, numbers and dates (it-IT / en-GB, following the UI language),
 * plus parsing of decimals typed by the user. Null shows as a dash.
 */
import { useTranslation } from 'react-i18next';

export const DASH = '—';

export type AppLocale = 'it-IT' | 'en-GB';

/** The Intl locale for a UI language ("it", "en"). */
export const localeFor = (language: string | undefined): AppLocale => (language?.startsWith('en') ? 'en-GB' : 'it-IT');

type Num = number | null | undefined;

export interface Formatters {
    locale: AppLocale;
    /** Money in the given currency (EUR by default). */
    money: (value: Num, currency?: string | null) => string;
    /** Money with an explicit sign, for gains, changes and signed amounts. */
    signedMoney: (value: Num, currency?: string | null) => string;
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
    /** A timestamp with date and time. */
    dateTime: (timestamp: string | null | undefined) => string;
    /** How long ago a timestamp was ("3 minuti fa", "3 minutes ago"), relative to `now` (ms). */
    age: (timestamp: string | null | undefined, now: number) => string;
    /** A number as an editable string with the locale's decimal separator. */
    toInput: (value: Num) => string;
}

const cache = new Map<AppLocale, Formatters>();

function create(locale: AppLocale): Formatters {
    const numberFormats = new Map<string, Intl.NumberFormat>();
    const nf = (key: string, options: Intl.NumberFormatOptions) => {
        let format = numberFormats.get(key);
        if (!format) {
            // true means "always" (Intl.NumberFormat v3): Italian would otherwise print 1234,56 but 12.345,67.
            format = new Intl.NumberFormat(locale, { useGrouping: true, ...options });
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

    return {
        locale,
        money: (value, currency) => (value == null ? DASH : currencyFormat(currency ?? 'EUR', false).format(value)),
        signedMoney: (value, currency) =>
            value == null ? DASH : currencyFormat(currency ?? 'EUR', true).format(value),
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
    };
}

export function formatters(locale: AppLocale): Formatters {
    let result = cache.get(locale);
    if (!result) {
        result = create(locale);
        cache.set(locale, result);
    }
    return result;
}

/** Formatters for the active UI language; components re-render when it changes. */
export function useFormat(): Formatters {
    const { i18n } = useTranslation();
    return formatters(localeFor(i18n.resolvedLanguage ?? i18n.language));
}

/** Mantine colour for a gain (positive) or a loss (negative); undefined for zero or null. */
export const gainColor = (value: Num): 'teal' | 'red' | undefined =>
    value == null || value === 0 ? undefined : value > 0 ? 'teal' : 'red';

const pad = (n: number) => String(n).padStart(2, '0');

/** A local date as yyyy-mm-dd. */
export const isoDate = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;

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

/**
 * Parses a decimal typed by the user in either locale: "1234.5", "1234,5", "1.234,5", "1,234.5" and "-12". With both
 * separators the last one is the decimal separator; a single kind repeated is a thousands separator. Returns null
 * when empty or invalid.
 */
export function parseDecimal(text: string): number | null {
    let normalized = text.trim().replace(/[\s'\u00a0\u202f]/g, '').replace(/^\u2212/, '-');
    if (normalized === '') return null;
    const lastComma = normalized.lastIndexOf(',');
    const lastDot = normalized.lastIndexOf('.');
    if (lastComma >= 0 && lastDot >= 0) {
        const decimal = lastComma > lastDot ? ',' : '.';
        const thousands = decimal === ',' ? '.' : ',';
        normalized = normalized.split(thousands).join('').replace(decimal, '.');
    } else if (lastComma >= 0) {
        normalized =
            normalized.indexOf(',') === lastComma ? normalized.replace(',', '.') : normalized.split(',').join('');
    } else if (lastDot >= 0 && normalized.indexOf('.') !== lastDot) {
        normalized = normalized.split('.').join('');
    }
    if (!/^-?(\d+\.?\d*|\.\d+)$/.test(normalized)) return null;
    const value = Number(normalized);
    return Number.isFinite(value) ? value : null;
}

/** The month (yyyy-MM) of an ISO date. */
export const monthOf = (iso: string) => iso.slice(0, 7);

/** A month (yyyy-MM) moved by `months` (negative: back). */
export function addMonths(yearMonth: string, months: number): string {
    const [year, month] = yearMonth.split('-').map(Number);
    const d = new Date(year, month - 1 + months, 1);
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}`;
}

/** Whether a number has at most `digits` decimals (the API takes money with 2). */
export const hasAtMostDecimals = (value: number, digits: number) =>
    Math.abs(Math.round(value * 10 ** digits) - value * 10 ** digits) < 1e-6;
