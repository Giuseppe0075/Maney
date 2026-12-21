import type { InstrumentAddRequest, TaxTreatment } from '../types/investments';
import { PERCENT_DECIMALS, parseDecimal, type AppLocale } from './format';

export const TAX_TREATMENTS: readonly TaxTreatment[] = ['FUND', 'OTHER'];

/** The rate the add form starts from, in percent (Italian capital-gains tax). */
export const DEFAULT_TAX_PERCENT = 26;

/** Removes blanks and upper-cases, so a pasted "ie00 b4l5 y983" is accepted. */
export function normalizeIsin(text: string): string {
    return text.replace(/\s/g, '').toUpperCase();
}

/**
 * Why a typed ISIN can't be sent, null when it can: ISO 6166, country code, 9 alphanumerics and a Luhn check digit (as
 * the backend's `@ValidIsin`). The text is normalized first.
 */
export function isinError(text: string): 'required' | 'format' | 'checkDigit' | null {
    const isin = normalizeIsin(text);
    if (isin === '') return 'required';
    if (!/^[A-Z]{2}[A-Z0-9]{9}[0-9]$/.test(isin)) return 'format';
    // Letters become two digits (A=10 ... Z=35), then Luhn runs on the whole digit string, check digit included.
    const digits = [...isin].map(c => parseInt(c, 36).toString()).join('');
    let sum = 0;
    for (let i = 0; i < digits.length; i++) {
        let d = Number(digits[digits.length - 1 - i]);
        if (i % 2 === 1) {
            d *= 2;
            if (d > 9) d -= 9;
        }
        sum += d;
    }
    return sum % 10 === 0 ? null : 'checkDigit';
}

/** A stored rate (fraction, 0.26) as a percent value (26), rounded to the 2 decimals the form takes. */
export function taxRatePercent(rate: number): number {
    return Math.round(rate * 10_000) / 100;
}

/**
 * The typed percent as the fraction the API takes (4 decimals: 2 on the percentage), or why it can't be: empty or not a
 * number between 0 and 100 (`invalid`), more than 2 decimals (`tooManyDecimals`).
 */
export function parseTaxRate(text: string, locale: AppLocale): { rate: number } | { error: 'invalid' | 'tooManyDecimals' } {
    const { value, error } = parseDecimal(text, locale, PERCENT_DECIMALS);
    if (error === 'tooManyDecimals') return { error };
    if (value == null || value < 0 || value > 100) return { error: 'invalid' };
    return { rate: Number((value / 100).toFixed(4)) };
}

/** The add request: without a picked treatment the field is left out, so the server picks it from the product type. */
/** A ticker as the backend takes it: a letter or digit, then up to 19 letters, digits, dots, carets or dashes. */
const TICKER = /^[A-Z0-9][A-Z0-9.^-]{0,19}$/;

/**
 * What the add field holds: an ISIN (12 characters shaped like one, check digit included), a ticker, or why it is
 * neither. Something shaped like an ISIN with a wrong check digit is a mistyped ISIN, not a ticker.
 */
export function instrumentQuery(text: string): { isin: string } | { ticker: string } | { error: 'required' | 'format' | 'checkDigit' } {
    const value = normalizeIsin(text);
    if (value === '') return { error: 'required' };
    if (/^[A-Z]{2}[A-Z0-9]{9}[0-9]$/.test(value)) {
        const problem = isinError(value);
        return problem ? { error: problem } : { isin: value };
    }
    return TICKER.test(value) ? { ticker: value } : { error: 'format' };
}

export function addInstrumentRequest(isin: string, rate: number, treatment: TaxTreatment | null): InstrumentAddRequest {
    return { isin: normalizeIsin(isin), taxRate: rate, ...(treatment && { taxTreatment: treatment }) };
}
