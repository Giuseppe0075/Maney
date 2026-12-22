import type { Account } from '../types/ledger';
import { parseDecimal, type AppLocale } from '../utils/format';

export function readStorage(key: string): string | null {
    try {
        return localStorage.getItem(key);
    } catch {
        return null;
    }
}

export function writeStorage(key: string, value: string) {
    try {
        localStorage.setItem(key, value);
    } catch {
        // Private mode: nothing to remember.
    }
}

/** Open accounts, plus those a record being edited already uses even if archived since. */
export const usableAccounts = (accounts: Account[] | undefined, keep: readonly (number | null | undefined)[] = []) =>
    (accounts ?? []).filter(account => !account.archived || keep.includes(account.id));

export const accountOptions = (accounts: Account[]) =>
    accounts.map(a => ({ value: String(a.id), label: a.currency === 'EUR' ? a.name : `${a.name} (${a.currency})` }));

/** The account to preselect: the remembered one if still there, else the first checking account, else any. */
export function defaultAccount(accounts: Account[], key: string, exclude?: string | null): string | null {
    const remembered = readStorage(key);
    if (remembered && remembered !== exclude && accounts.some(a => String(a.id) === remembered)) return remembered;
    const candidates = accounts.filter(a => !a.archived && String(a.id) !== exclude);
    const fallback = candidates.find(a => a.type === 'CHECKING') ?? candidates[0];
    return fallback ? String(fallback.id) : null;
}

export const amountPlaceholder = (locale: AppLocale) => (locale === 'it-IT' ? '0,00' : '0.00');

export const positive = (text: string, locale: AppLocale, decimals: number) => {
    const { value, error } = parseDecimal(text, locale, decimals);
    return { value: value != null && value > 0 ? value : null, tooPrecise: error === 'tooManyDecimals' };
};
