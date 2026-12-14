import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, type ProblemDetail } from '../api/client';
import type { BankImport, BankImportRow, RowReview } from '../types/bankImport';
import { AUTOSAVE_DELAY_MS, ReviewSaver, classifyFailure, type SaverDeps } from './reviewSaver';

const row = (id: number, overrides: Partial<BankImportRow> = {}): BankImportRow => ({
    id,
    rowNumber: id + 1,
    date: '2026-12-01',
    amount: -10,
    currency: 'EUR',
    description: `Shop ${id}`,
    counterparty: null,
    externalId: null,
    status: 'PENDING',
    kind: 'EXPENSE',
    categoryId: null,
    transferAccountId: null,
    note: null,
    tags: [],
    suggestionSource: 'NONE',
    suggestedRuleId: null,
    suggestionProbability: null,
    suggestionFit: null,
    suggestionAlternatives: [],
    suggestionUnsure: false,
    userDecided: false,
    duplicateOf: null,
    otherSideImportId: null,
    otherSideRowId: null,
    possibleDuplicate: false,
    transactionId: null,
    merchant: 'shop',
    merchantCategory: null,
    ...overrides,
});

const bankImport = (rows: BankImportRow[], status: BankImport['status'] = 'REVIEW'): BankImport => ({
    id: 7,
    accountId: 1,
    fileName: 'x.csv',
    uploadedAt: '2026-12-11T00:00:00Z',
    committedAt: null,
    status,
    mappingName: null,
    preset: 'REVOLUT',
    format: 'REVOLUT',
    rowsRead: rows.length,
    rowsSkipped: 0,
    counts: { total: rows.length, pending: rows.length, accepted: 0, skipped: 0, duplicates: 0 },
    assistantAvailable: false,
    errors: [],
    warnings: [],
    reconciliation: null,
    rows,
});

const item = (rowId: number, overrides: Partial<RowReview> = {}): RowReview => ({
    rowId,
    status: 'ACCEPTED',
    kind: 'EXPENSE',
    categoryId: 1,
    transferAccountId: null,
    note: null,
    tags: [],
    ...overrides,
});

const problem = (status: number, body: ProblemDetail) => new ApiError(status, body);

/** A saver over rows 1..n with fake API calls; `send` answers with the import unless told otherwise. */
function setup(n = 3, rows = Array.from({ length: n }, (_, i) => row(i + 1))) {
    const initial = bankImport(rows);
    const send = vi.fn<SaverDeps['send']>(() => Promise.resolve(initial));
    const get = vi.fn<SaverDeps['get']>(() => Promise.resolve(initial));
    const describe = vi.fn((err: unknown) => (err instanceof Error ? `shown: ${err.message}` : 'shown'));
    const saver = new ReviewSaver(initial, { send, get, describe });
    saver.attach();
    const sentIds = (call: number) => send.mock.calls[call][1].map(i => i.rowId);
    return { saver, send, get, describe, initial, sentIds };
}

beforeEach(() => vi.useFakeTimers());
afterEach(() => vi.useRealTimers());

describe('autosave', () => {
    it('saves once, shortly after the last edit', async () => {
        const { saver, send, sentIds } = setup();
        saver.edit([item(1)]);
        await vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS - 100);
        saver.edit([item(2)]);
        await vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS - 1);
        expect(send).not.toHaveBeenCalled();
        await vi.advanceTimersByTimeAsync(1);
        expect(send).toHaveBeenCalledTimes(1);
        expect(sentIds(0)).toEqual([1, 2]);
        expect(saver.getState().queued.size).toBe(0);
    });

    it('splits the queue into batches of at most 200 remembered items', async () => {
        const { saver, send } = setup(250);
        saver.edit(Array.from({ length: 250 }, (_, i) => item(i + 1, { remember: true })));
        await saver.flush();
        expect(send.mock.calls.map(call => call[1].length)).toEqual([200, 50]);
        expect(saver.getState().remembered.size).toBe(250);
    });

    it('lets edits made during a save wait for the debounce', async () => {
        const { saver, send, initial } = setup();
        let answer: (value: BankImport) => void = () => {};
        send.mockImplementationOnce(() => new Promise(resolve => (answer = resolve)));
        saver.edit([item(1)]);
        await vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS);
        saver.edit([item(2)]);
        answer(initial);
        await vi.advanceTimersByTimeAsync(0);
        expect(send).toHaveBeenCalledTimes(1);
        await vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS);
        expect(send).toHaveBeenCalledTimes(2);
    });

    it('stops after a failure and retries with the next edit', async () => {
        const { saver, send } = setup();
        send.mockRejectedValueOnce(new TypeError('offline'));
        saver.edit([item(1)]);
        await vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS);
        expect(saver.getState().error).toBe('shown: offline');
        expect([...saver.getState().queued.keys()]).toEqual([1]);
        await vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS * 3);
        expect(send).toHaveBeenCalledTimes(1);
        saver.edit([item(2)]);
        expect(saver.getState().error).toBeNull();
        await vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS);
        expect(send).toHaveBeenCalledTimes(2);
    });

    it('still sends what is left after the page goes away, also behind a running save', async () => {
        const { saver, send, initial, sentIds } = setup();
        let answer: (value: BankImport) => void = () => {};
        send.mockImplementationOnce(() => new Promise(resolve => (answer = resolve)));
        saver.edit([item(1)]);
        await vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS);
        saver.edit([item(2)]);
        saver.detach();
        answer(initial);
        await vi.advanceTimersByTimeAsync(0);
        expect(send).toHaveBeenCalledTimes(2);
        expect(sentIds(1)).toEqual([2]);
    });
});

describe('refused rows', () => {
    it('keeps a refused row with its edit and the reason, and sends the rest at once', async () => {
        const { saver, send, sentIds } = setup();
        send.mockRejectedValueOnce(
            problem(400, { detail: 'Row 3: money leaves the account…', code: 'ROW_KIND_SIGN', rowNumber: 3 }),
        );
        saver.edit([item(1), item(2, { kind: 'INCOME', note: 'typed' }), item(3)]);
        await vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS);
        expect(send).toHaveBeenCalledTimes(2);
        expect(sentIds(1)).toEqual([1, 3]);
        const state = saver.getState();
        expect(state.refused.get(2)).toEqual({ code: 'ROW_KIND_SIGN', detail: 'money leaves the account…' });
        expect(state.held.get(2)).toMatchObject({ kind: 'INCOME', note: 'typed' });
        expect(state.error).toBeNull();
    });

    it('reads the row number from the detail when the problem has no property', async () => {
        const { saver, send } = setup();
        send.mockRejectedValueOnce(problem(400, { detail: 'Row 2: something new' }));
        saver.edit([item(1), item(2)]);
        await saver.flush();
        expect(saver.getState().refused.get(1)).toEqual({ code: null, detail: 'something new' });
    });

    it('counts a refused edit as unsaved until it is changed or reverted', async () => {
        const { saver, send } = setup();
        send.mockRejectedValueOnce(problem(400, { detail: 'Row 2: no', code: 'ROW_INVALID', rowNumber: 2 }));
        saver.edit([item(1)]);
        expect(await saver.flush()).toBe(false);
        saver.revert(1);
        expect(saver.getState().refused.size).toBe(0);
        expect(await saver.flush()).toBe(true);
        saver.edit([item(1, { note: 'fixed' })]);
        expect(await saver.flush()).toBe(true);
        expect(send).toHaveBeenCalledTimes(2);
    });

    it('maps field errors on rows[i] to the batch item', () => {
        const batch = [item(1), item(2, { tags: ['x'.repeat(60)] })];
        const err = problem(400, {
            detail: 'Some fields are invalid',
            code: 'VALIDATION',
            fieldErrors: { 'rows[1].tags[0]': 'size must be between 0 and 50' },
        });
        const failure = classifyFailure(err, batch, [row(1), row(2)]);
        expect(failure).toEqual({
            kind: 'rows',
            refused: new Map([[2, { code: null, detail: 'tags[0]: size must be between 0 and 50' }]]),
        });
    });

    it('refuses the rows that point to a category or account that is gone (404)', async () => {
        const { saver, send, get, sentIds } = setup(3, [row(1), row(2, { categoryId: 4 }), row(3)]);
        send.mockRejectedValueOnce(problem(404, { detail: 'Category not found' }));
        saver.edit([item(1, { categoryId: 99 }), item(2, { categoryId: 4, status: 'SKIPPED' })]);
        await saver.flush();
        expect(get).toHaveBeenCalledTimes(1);
        expect(saver.getState().refused.get(1)).toEqual({ code: 'GONE', detail: 'Category not found' });
        expect(sentIds(1)).toEqual([2]);
    });

    it('treats a 404 for the import itself as closed', async () => {
        const { saver, send, get } = setup();
        send.mockRejectedValueOnce(problem(404, { detail: 'Import not found' }));
        get.mockRejectedValueOnce(problem(404, { detail: 'Import not found' }));
        saver.edit([item(1)]);
        expect(await saver.flush()).toBe(false);
        expect(saver.getState().queued.size).toBe(0);
        expect(saver.getState().refused.size).toBe(0);
    });
});

describe('an import no longer in review (409)', () => {
    it('drops the queue, shows the reason and takes the committed import', async () => {
        const { saver, send, get, initial } = setup();
        send.mockRejectedValueOnce(problem(409, { detail: 'not in review', code: 'IMPORT_NOT_OPEN', importStatus: 'COMMITTED' }));
        get.mockResolvedValueOnce({ ...initial, status: 'COMMITTED' });
        saver.edit([item(1), item(2)]);
        expect(await saver.flush()).toBe(false);
        const state = saver.getState();
        expect(state.queued.size + state.inFlight.size + state.held.size).toBe(0);
        expect(state.error).toBe('shown: not in review');
        expect(state.current.status).toBe('COMMITTED');
        saver.edit([item(3)]);
        expect(saver.getState().queued.size).toBe(0);
    });
});

describe('what gets queued', () => {
    it('turns an accepted transfer without its other account back into pending', () => {
        const { saver } = setup();
        saver.edit([item(1, { kind: 'TRANSFER', categoryId: null, transferAccountId: null })]);
        expect(saver.getState().queued.get(1)).toMatchObject({ kind: 'TRANSFER', status: 'PENDING' });
    });

    it('keeps remember only where it can work', () => {
        const { saver } = setup(3, [row(1), row(2, { merchant: '' }), row(3)]);
        saver.edit([
            item(1, { kind: 'TRANSFER', categoryId: null, transferAccountId: 5, remember: true }),
            item(2, { remember: true }),
            item(3, { categoryId: null, remember: true }),
        ]);
        for (const id of [1, 2, 3]) expect('remember' in saver.getState().queued.get(id)!).toBe(false);
    });

    it('carries remember to a newer edit of the row, and drops it when the row becomes a transfer', () => {
        const { saver } = setup();
        saver.edit([item(1, { remember: true })]);
        saver.edit([item(1, { note: 'n' })]);
        expect(saver.getState().queued.get(1)).toMatchObject({ note: 'n', remember: true });
        saver.edit([item(1, { kind: 'TRANSFER', categoryId: null, transferAccountId: 5 })]);
        expect('remember' in saver.getState().queued.get(1)!).toBe(false);
        saver.edit([item(1, { remember: true })]);
        saver.edit([item(1, { remember: false })]);
        expect('remember' in saver.getState().queued.get(1)!).toBe(false);
    });

    it('does not send remember again once it was saved', async () => {
        const { saver, send } = setup();
        saver.edit([item(1, { remember: true })]);
        await saver.flush();
        saver.edit([item(1, { note: 'later', remember: true })]);
        await saver.flush();
        expect(send.mock.calls[0][1][0].remember).toBe(true);
        expect('remember' in send.mock.calls[1][1][0]).toBe(false);
    });

    it('cuts the note and tags to what the API takes', () => {
        const { saver } = setup();
        saver.edit([item(1, { note: 'n'.repeat(300), tags: [' a ', 'a', '', 't'.repeat(60), ...Array.from({ length: 30 }, (_, i) => `x${i}`)] })]);
        const queued = saver.getState().queued.get(1)!;
        expect(queued.note).toHaveLength(255);
        expect(queued.tags).toHaveLength(20);
        expect(queued.tags?.slice(0, 2)).toEqual(['a', 't'.repeat(50)]);
    });
});
