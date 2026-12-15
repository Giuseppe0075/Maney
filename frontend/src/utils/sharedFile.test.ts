import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { accountForFile, fileSignature, forgetSharedFile, parseSharedParam, readSharedFile, rememberAccountForFile } from './sharedFile';

const NOW = 1_800_000_000_000;

describe('shared file', () => {
    let stored: Response | undefined;

    beforeEach(() => {
        vi.stubGlobal('caches', {
            open: async () => ({ match: async () => stored?.clone() }),
            delete: async () => {
                stored = undefined;
                return true;
            },
        });
    });

    afterEach(() => {
        vi.unstubAllGlobals();
        stored = undefined;
    });

    const share = (receivedAt: number, name = 'conto è.csv') =>
        new Response('Data;Importo\n', {
            headers: { 'X-File-Name': encodeURIComponent(name), 'X-Received-At': String(receivedAt) },
        });

    it('is read with its name and stays until it is forgotten', async () => {
        stored = share(NOW - 60_000);

        const file = await readSharedFile(NOW);

        expect(file?.name).toBe('conto è.csv');
        expect(await file?.text()).toBe('Data;Importo\n');
        expect(await readSharedFile(NOW)).not.toBeNull();
        await forgetSharedFile();
        expect(await readSharedFile(NOW)).toBeNull();
    });

    it('is not offered when it is old or has no date', async () => {
        stored = share(NOW - 16 * 60_000);
        expect(await readSharedFile(NOW)).toBeNull();
        stored = new Response('x');
        expect(await readSharedFile(NOW)).toBeNull();
    });
});

describe('account of a file', () => {
    const storage = () => {
        const values = new Map<string, string>();
        return {
            getItem: (key: string) => values.get(key) ?? null,
            setItem: (key: string, value: string) => void values.set(key, value),
        } as Storage;
    };

    it('is the last one used for files with the same first line', () => {
        const s = storage();
        rememberAccountForFile('Type,Amount\nCard,1\n', '1', s);
        rememberAccountForFile('Data;Importo\n1;2\n', '2', s);
        rememberAccountForFile('\r\ntype,amount\r\nCard,9\r\n', '3', s);

        expect(accountForFile('Type,Amount\nTransfer,5\n', s)).toBe('3');
        expect(accountForFile('Data;Importo\n', s)).toBe('2');
        expect(accountForFile('Something,Else\n', s)).toBeNull();
    });

    it('survives broken storage and ignores empty files', () => {
        const s = storage();
        s.setItem('maney.bankImport.accountByHeader', '{broken');
        expect(accountForFile('Type,Amount\n', s)).toBeNull();
        rememberAccountForFile('\n \n', '1', s);
        expect(accountForFile('', s)).toBeNull();
        expect(fileSignature('\n\n A,B \n')).toBe('a,b');
    });
});

describe('parseSharedParam', () => {
    it('tells the file on this device from one waiting on the server', () => {
        expect(parseSharedParam(null)).toBeNull();
        expect(parseSharedParam('file')).toEqual({ kind: 'device' });
        expect(parseSharedParam('12')).toEqual({ kind: 'inbox', id: 12 });
        expect(parseSharedParam('failed')).toEqual({ kind: 'failed' });
        expect(parseSharedParam('12/../3')).toEqual({ kind: 'failed' });
    });
});
