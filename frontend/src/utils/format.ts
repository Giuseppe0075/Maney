/** Display helpers for money, prices, quantities and percentages (Italian locale). Null shows as a dash. */

export const DASH = '—';

/** Shown next to quote ages: prices are Deutsche Börse's delayed post-trade data. */
export const DELAY_NOTE = 'prezzi ritardati di ~15 min (Deutsche Börse)';

const eur = new Intl.NumberFormat('it-IT', { style: 'currency', currency: 'EUR' });
const eurSigned = new Intl.NumberFormat('it-IT', { style: 'currency', currency: 'EUR', signDisplay: 'exceptZero' });
const percentSigned = new Intl.NumberFormat('it-IT', {
    style: 'percent',
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
    signDisplay: 'exceptZero',
});
const percent = new Intl.NumberFormat('it-IT', { style: 'percent', maximumFractionDigits: 2 });
const quantityFormat = new Intl.NumberFormat('it-IT', { maximumFractionDigits: 8 });

export const money = (value: number | null | undefined) => (value == null ? DASH : eur.format(value));

/** Money with an explicit sign, for gains and changes. */
export const signedMoney = (value: number | null | undefined) => (value == null ? DASH : eurSigned.format(value));

/** A unit price in any currency, with up to 6 decimals (prices under 1 have them). */
export const price = (value: number | null | undefined, currency: string | null | undefined) => {
    if (value == null) return DASH;
    return new Intl.NumberFormat('it-IT', {
        style: 'currency',
        currency: currency ?? 'EUR',
        minimumFractionDigits: 2,
        maximumFractionDigits: 6,
    }).format(value);
};

/** A percent value as the API sends it (14.7 means 14.7%), with sign. */
export const signedPct = (value: number | null | undefined) => (value == null ? DASH : percentSigned.format(value / 100));

/** A percent value without sign, e.g. a weight. */
export const pct = (value: number | null | undefined) => (value == null ? DASH : percent.format(value / 100));

export const quantity = (value: number | null | undefined) => (value == null ? DASH : quantityFormat.format(value));

/** CSS class for a gain (positive) or a loss (negative). */
export const gainClass = (value: number | null | undefined) =>
    value == null || value === 0 ? undefined : value > 0 ? 'gain' : 'loss';

/** An ISO date (yyyy-mm-dd) as dd/mm/yyyy. */
export const date = (iso: string | null | undefined) =>
    iso ? new Date(`${iso}T00:00:00`).toLocaleDateString('it-IT') : DASH;

/** How long ago a timestamp was, e.g. "3 min fa". */
export function age(timestamp: string | null | undefined, now: number): string {
    if (!timestamp) return DASH;
    const then = new Date(timestamp).getTime();
    if (Number.isNaN(then)) return DASH;
    const minutes = Math.max(0, Math.floor((now - then) / 60_000));
    if (minutes < 1) return 'ora';
    if (minutes < 60) return `${minutes} min fa`;
    const hours = Math.floor(minutes / 60);
    if (hours < 24) return `${hours} h fa`;
    const days = Math.floor(hours / 24);
    return days === 1 ? 'ieri' : `${days} giorni fa`;
}

/** Today in local time as yyyy-mm-dd. */
export function today(): string {
    const d = new Date();
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

/**
 * Parses a decimal typed by the user: accepts "1234.5", "1234,5" and "1.234,5". Returns null when empty or invalid.
 */
export function parseDecimal(text: string): number | null {
    let normalized = text.trim().replace(/\s/g, '');
    if (normalized === '') return null;
    if (normalized.includes(',')) normalized = normalized.replace(/\./g, '').replace(',', '.');
    const value = Number(normalized);
    return Number.isFinite(value) ? value : null;
}

/** A number as an editable string with the Italian decimal comma. */
export const toInput = (value: number | null | undefined) => (value == null ? '' : String(value).replace('.', ','));
