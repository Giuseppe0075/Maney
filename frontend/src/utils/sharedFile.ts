/**
 * The file shared to the installed app from another one (Android's share menu). The service worker leaves it in a cache
 * of its own (public/share-target.js, same names) and opens the bank import with `?shared=file`, or `?shared=failed`.
 */
const SHARE_CACHE = 'maney-shared-file';
const SHARE_KEY = '/shared-file';

/** Long enough to log in first; after that a forgotten statement is not offered, perhaps to someone else. */
const MAX_AGE_MS = 15 * 60 * 1000;

/** The shared file, or null when there is none or it is too old. It stays stored until {@link forgetSharedFile}. */
export async function readSharedFile(now = Date.now()): Promise<File | null> {
    if (!('caches' in globalThis)) return null;
    const response = await (await caches.open(SHARE_CACHE)).match(SHARE_KEY);
    if (!response) return null;
    const age = now - Number(response.headers.get('X-Received-At'));
    if (!(age >= 0 && age <= MAX_AGE_MS)) return null;
    const name = decodeURIComponent(response.headers.get('X-File-Name') ?? '') || 'file.csv';
    return new File([await response.arrayBuffer()], name, { type: 'text/csv' });
}

export async function forgetSharedFile(): Promise<void> {
    if ('caches' in globalThis) await caches.delete(SHARE_CACHE);
}

const ACCOUNTS_KEY = 'maney.bankImport.accountByHeader';
const MAX_REMEMBERED = 20;

/** What a bank's files have in common: their first line, which is the column names in most exports. */
export function fileSignature(text: string): string {
    const first = text.split(/\r?\n/).find(line => line.trim() !== '') ?? '';
    return first.trim().toLowerCase().slice(0, 300);
}

function remembered(storage: Storage): [string, string][] {
    try {
        const value: unknown = JSON.parse(storage.getItem(ACCOUNTS_KEY) ?? '[]');
        return Array.isArray(value) ? (value as [string, string][]) : [];
    } catch {
        return [];
    }
}

/** The account that a file like this one was last uploaded to from this device. */
export function accountForFile(text: string, storage: Storage = localStorage): string | null {
    const signature = fileSignature(text);
    return remembered(storage).find(([known]) => known === signature)?.[1] ?? null;
}

export function rememberAccountForFile(text: string, accountId: string, storage: Storage = localStorage): void {
    const signature = fileSignature(text);
    if (!signature) return;
    const others = remembered(storage).filter(([known]) => known !== signature);
    try {
        storage.setItem(ACCOUNTS_KEY, JSON.stringify([[signature, accountId], ...others].slice(0, MAX_REMEMBERED)));
    } catch {
        // Private mode: not remembered.
    }
}

/** What `?shared=` on the bank import page points to: the file on this device, one waiting on the server, or neither. */
export type SharedSource = { kind: 'device' } | { kind: 'inbox'; id: number } | { kind: 'failed' };

export function parseSharedParam(value: string | null): SharedSource | null {
    if (!value) return null;
    if (value === 'file') return { kind: 'device' };
    return /^\d+$/.test(value) ? { kind: 'inbox', id: Number(value) } : { kind: 'failed' };
}
