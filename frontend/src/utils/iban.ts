/**
 * IBANs as the backend stores them (docs/statement-adapters.md): upper case, no spaces, checked loosely (country, check
 * digits, 10 to 30 letters or digits; the checksum is not verified).
 */
const IBAN = /^[A-Z]{2}\d{2}[A-Z0-9]{10,30}$/;

/** Upper case with every whitespace removed, as the server saves it; blank → null. */
export function normalizeIban(value: string): string | null {
    const compact = value.replace(/\s+/g, '').toUpperCase();
    return compact === '' ? null : compact;
}

/** True for a normalised IBAN the server accepts. */
export function isValidIban(normalized: string): boolean {
    return IBAN.test(normalized);
}

/** In groups of four for reading, e.g. "IT60 X054 2811 1010 0000 0123 456". */
export function formatIban(iban: string): string {
    return (normalizeIban(iban) ?? '').replace(/(.{4})(?=.)/g, '$1 ');
}
