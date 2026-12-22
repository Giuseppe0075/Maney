import { describe, expect, it } from 'vitest';
import { ApiError } from '../api/client';
import type { BankImport, BankImportRow, RowReview } from '../types/bankImport';
import {
    acceptReady,
    batchReviews,
    changeRow,
    likeThisOne,
    explainCommitError,
    filterCounts,
    listedRowNumbers,
    matchesFilter,
    mergeBack,
    newlyDuplicated,
    normalizeMerchant,
    problemRowNumbers,
    rowProblem,
    skipPossibleDuplicates,
    splitTooLongTags,
    switchKind,
    testRule,
    withEdits,
} from './bankReview';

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
    merchant: `shop`,
    merchantCategory: null,
    ...overrides,
});

const item = (rowId: number, remember = false): RowReview => ({
    rowId,
    status: 'ACCEPTED',
    kind: 'EXPENSE',
    categoryId: 1,
    transferAccountId: null,
    note: null,
    tags: [],
    ...(remember ? { remember: true } : {}),
});

describe('filters', () => {
    const rows = [
        row(1),
        row(2, { categoryId: 5 }),
        row(3, { status: 'DUPLICATE', duplicateOf: 9 }),
        row(4, { possibleDuplicate: true, duplicateOf: 8 }),
        row(5, { status: 'ACCEPTED', categoryId: 5 }),
        row(6, { status: 'SKIPPED' }),
        row(7, { kind: 'TRANSFER', amount: 50 }),
        row(8, { status: 'ACCEPTED' }),
        row(9, { suggestionUnsure: true }),
        row(10, { status: 'ACCEPTED', categoryId: 5, suggestionUnsure: true }),
    ];

    it('counts each filter', () => {
        expect(filterCounts(rows, new Set([2]))).toEqual({
            all: 10,
            pending: 5,
            // Unsure rows still to decide.
            unsure: 1,
            possibleDuplicates: 1,
            duplicates: 1,
            // Pending or accepted expenses/incomes without a category; transfers never have one.
            uncategorized: 4,
            accepted: 3,
            skipped: 1,
            errors: 1,
        });
    });

    it('treats skipped and duplicate rows as not uncategorized', () => {
        expect(matchesFilter(rows[5], 'uncategorized', new Set())).toBe(false);
        expect(matchesFilter(rows[2], 'uncategorized', new Set())).toBe(false);
        expect(matchesFilter(rows[7], 'uncategorized', new Set())).toBe(true);
    });

    it('lists unsure rows only while they wait for a decision', () => {
        expect(matchesFilter(rows[8], 'unsure', new Set())).toBe(true);
        expect(matchesFilter(rows[9], 'unsure', new Set())).toBe(false);
        expect(matchesFilter(rows[0], 'unsure', new Set())).toBe(false);
    });
});

describe('changeRow and withEdits', () => {
    it('drops the category when a row becomes a transfer, and the account when it stops being one', () => {
        expect(changeRow(row(1, { categoryId: 5 }), { kind: 'TRANSFER' })).toMatchObject({ kind: 'TRANSFER', categoryId: null });
        expect(changeRow(row(1, { kind: 'TRANSFER', transferAccountId: 3 }), { kind: 'EXPENSE' })).toMatchObject({
            kind: 'EXPENSE',
            transferAccountId: null,
        });
    });

    it('brings the category back when a row goes from transfer back to expense or income', () => {
        const parked = new Map<number, number>();
        const expense = row(1, { status: 'ACCEPTED', categoryId: 5 });
        const toTransfer = changeRow(expense, switchKind(expense, 'TRANSFER', parked));
        expect(toTransfer).toMatchObject({ kind: 'TRANSFER', categoryId: null });
        // Saved as a transfer meanwhile: the server's row has no category any more.
        const transfer = row(1, { status: 'PENDING', kind: 'TRANSFER', categoryId: null, transferAccountId: 3 });
        expect(changeRow(transfer, switchKind(transfer, 'EXPENSE', parked))).toMatchObject({
            kind: 'EXPENSE',
            categoryId: 5,
            transferAccountId: null,
        });
        // Brought back once: switching again from a transfer without one set aside keeps none.
        expect(switchKind(transfer, 'EXPENSE', parked)).toEqual({ kind: 'EXPENSE' });
        // A row that becomes a transfer without a category forgets an older one.
        parked.set(2, 9);
        expect(switchKind(row(2), 'TRANSFER', parked)).toEqual({ kind: 'TRANSFER' });
        expect(parked.has(2)).toBe(false);
        // Not switching kind changes nothing.
        expect(switchKind(expense, 'EXPENSE', parked)).toEqual({ kind: 'EXPENSE' });
    });

    it('tells apart tags over the length limit', () => {
        const long = 'x'.repeat(51);
        expect(splitTooLongTags(['ok', long, ` ${'y'.repeat(50)} `])).toEqual({
            kept: ['ok', ` ${'y'.repeat(50)} `],
            tooLong: [long],
        });
    });

    it('keeps the other fields and adds remember only when asked', () => {
        const edit = changeRow(row(1, { note: 'x', tags: ['a'] }), { categoryId: 7 }, true);
        expect(edit).toEqual({
            rowId: 1,
            status: 'PENDING',
            kind: 'EXPENSE',
            categoryId: 7,
            transferAccountId: null,
            note: 'x',
            tags: ['a'],
            remember: true,
        });
        expect('remember' in changeRow(row(1), { categoryId: 7 })).toBe(false);
    });

    it('puts an accepted row back to pending when it becomes a transfer without an account, keeping the note', () => {
        const accepted = row(1, { status: 'ACCEPTED', categoryId: 5, note: 'typed' });
        expect(changeRow(accepted, { kind: 'TRANSFER' })).toMatchObject({ status: 'PENDING', kind: 'TRANSFER', note: 'typed' });
        const transfer = row(1, { status: 'ACCEPTED', kind: 'TRANSFER', transferAccountId: 3 });
        expect(changeRow(transfer, { transferAccountId: null })).toMatchObject({ status: 'PENDING' });
        expect(changeRow(transfer, { note: 'x' })).toMatchObject({ status: 'ACCEPTED' });
    });

    it('drops remember for a transfer, a row without category or without merchant', () => {
        expect('remember' in changeRow(row(1, { categoryId: 5 }), { kind: 'TRANSFER' }, true)).toBe(false);
        expect('remember' in changeRow(row(1), { categoryId: null }, true)).toBe(false);
        expect('remember' in changeRow(row(1, { merchant: ' ' }), { categoryId: 5 }, true)).toBe(false);
    });

    it('lays edits over the rows they change only', () => {
        const rows = [row(1), row(2)];
        const result = withEdits(rows, new Map([[2, changeRow(rows[1], { status: 'SKIPPED', tags: null })]]));
        expect(result[0]).toBe(rows[0]);
        expect(result[1]).toMatchObject({ status: 'SKIPPED', tags: [] });
    });
});

describe('mergeBack', () => {
    it('keeps the newer edit of a row but not at the cost of its remember flag', () => {
        const failed = new Map([
            [1, item(1, true)],
            [2, item(2)],
        ]);
        const newer = new Map([[1, { ...item(1), categoryId: 9 }]]);
        const merged = mergeBack(failed, newer);
        expect(merged.get(1)).toMatchObject({ categoryId: 9, remember: true });
        expect(merged.get(2)).toEqual(item(2));
    });
});

describe('batchReviews', () => {
    it('sends everything in one batch when the limits allow', () => {
        const items = [item(1), item(2, true), item(3)];
        expect(batchReviews(items)).toEqual([items]);
    });

    it('starts a new batch after the maximum of remembered items, keeping the order', () => {
        const items = [item(1, true), item(2), item(3, true), item(4, true), item(5)];
        expect(batchReviews(items, 2).map(b => b.map(i => i.rowId))).toEqual([
            [1, 2, 3],
            [4, 5],
        ]);
    });

    it('caps the items per batch', () => {
        const items = [1, 2, 3, 4, 5].map(id => item(id));
        expect(batchReviews(items, 200, 2).map(b => b.length)).toEqual([2, 2, 1]);
    });

    it('splits 450 remembered items into batches of 200', () => {
        const items = Array.from({ length: 450 }, (_, i) => item(i, true));
        expect(batchReviews(items).map(b => b.length)).toEqual([200, 200, 50]);
    });

    it('returns no batch for no items', () => {
        expect(batchReviews([])).toEqual([]);
    });
});

describe('bulk actions', () => {
    const rows = [
        row(1, { categoryId: 5 }),
        row(2),
        row(3, { categoryId: 5, possibleDuplicate: true }),
        row(4, { kind: 'TRANSFER', transferAccountId: 2 }),
        row(5, { kind: 'TRANSFER' }),
        row(6, { categoryId: 5, status: 'SKIPPED' }),
    ];

    it('accepts pending rows with a category or a transfer account, never possible duplicates', () => {
        expect(acceptReady(rows).map(r => [r.rowId, r.status])).toEqual([
            [1, 'ACCEPTED'],
            [4, 'ACCEPTED'],
        ]);
    });

    it('skips pending possible duplicates', () => {
        expect(skipPossibleDuplicates(rows).map(r => [r.rowId, r.status])).toEqual([[3, 'SKIPPED']]);
    });
});

describe('API messages', () => {
    it('reads the row of a refused review item', () => {
        expect(rowProblem('Row 5: money comes in, so it is an income or a transfer, not an expense')).toEqual({
            rowNumber: 5,
            reason: 'money comes in, so it is an income or a transfer, not an expense',
        });
        expect(rowProblem('Import not found')).toBeNull();
    });

    it('lists the rows of a conflict', () => {
        expect(listedRowNumbers('5 rows are still to review: rows 2, 3, 4, 5, 6')).toEqual([2, 3, 4, 5, 6]);
        expect(
            listedRowNumbers(
                '1 accepted transfers are already in the ledger (their other side was imported or entered after this file was uploaded) and are now marked as duplicates: row 12. Check them and commit again.',
            ),
        ).toEqual([12]);
        expect(listedRowNumbers('2 accepted rows are already in the ledger (imported since this file was uploaded): skip rows 4, 9')).toEqual([4, 9]);
        expect(listedRowNumbers('31 rows are still to review: rows 2, 3, ...')).toEqual([2, 3]);
        expect(listedRowNumbers('no list')).toEqual([]);
    });

    it('finds the rows the commit marked as duplicates', () => {
        const before = [row(1, { status: 'ACCEPTED' }), row(2, { status: 'DUPLICATE' }), row(3, { status: 'ACCEPTED' })];
        const after = [row(1, { status: 'DUPLICATE' }), row(2, { status: 'DUPLICATE' }), row(3, { status: 'ACCEPTED' })];
        expect(newlyDuplicated(before, after)).toEqual([1]);
    });
});

describe('testRule', () => {
    it('normalizes merchants like the server', () => {
        expect(normalizeMerchant('AMZN Mktp IT*2K4L5')).toBe('amzn mktp it');
        expect(normalizeMerchant('PayPal *Netflix')).toBe('paypal netflix');
        expect(normalizeMerchant('Caffè  Roma 12')).toBe('caffè roma');
    });

    it('matches CONTAINS case-insensitively and after normalization', () => {
        expect(testRule('netflix', 'CONTAINS', 'PAYPAL *NETFLIX.COM')).toEqual({ ok: true, matches: true });
        expect(testRule('amzn mktp', 'CONTAINS', 'AMZN Mktp IT*2K4L5')).toEqual({ ok: true, matches: true });
        expect(testRule('spotify', 'CONTAINS', 'Netflix')).toEqual({ ok: true, matches: false });
    });

    it('matches EQUALS on the whole text', () => {
        expect(testRule('esselunga', 'EQUALS', 'ESSELUNGA *1234')).toEqual({ ok: true, matches: true });
        expect(testRule('esselunga', 'EQUALS', 'Esselunga Milano')).toEqual({ ok: true, matches: false });
    });

    it('runs a REGEX case-insensitively and reports bad ones', () => {
        expect(testRule('^uber\\s*(eats)?', 'REGEX', 'UBER EATS')).toEqual({ ok: true, matches: true });
        expect(testRule('(a', 'REGEX', 'a')).toMatchObject({ ok: false, error: 'invalidRegex' });
        expect(testRule('(a)\\1', 'REGEX', 'aa')).toEqual({ ok: false, error: 'backReference' });
        expect(testRule('a\\\\1', 'REGEX', 'a\\1')).toEqual({ ok: true, matches: true });
    });
});

const imported = (rows: BankImportRow[], status: BankImport['status'] = 'REVIEW'): BankImport => ({
    id: 1,
    accountId: 1,
    fileName: null,
    uploadedAt: '2026-12-11T00:00:00Z',
    committedAt: null,
    status,
    mappingName: null,
    preset: 'REVOLUT',
    format: 'REVOLUT',
    rowsRead: rows.length,
    rowsSkipped: 0,
    counts: {
        total: rows.length,
        pending: rows.filter(r => r.status === 'PENDING').length,
        accepted: 0,
        skipped: 0,
        duplicates: 0,
    },
    assistantAvailable: false,
    errors: [],
    warnings: [],
    reconciliation: null,
    rows,
});

describe('problemRowNumbers', () => {
    it('prefers the rowNumber and rowNumbers properties, then the detail', () => {
        expect(problemRowNumbers(new ApiError(400, { detail: 'Row 9: x', rowNumber: 4 }))).toEqual([4]);
        expect(problemRowNumbers(new ApiError(409, { detail: 'rows 2, 3', rowNumbers: [2, 3, 40] }))).toEqual([2, 3, 40]);
        expect(problemRowNumbers(new ApiError(400, { detail: 'Row 9: x' }))).toEqual([9]);
        expect(problemRowNumbers(new ApiError(409, { detail: '2 rows are still to review: rows 5, 6' }))).toEqual([5, 6]);
    });
});

describe('explainCommitError', () => {
    const before = [row(1, { status: 'ACCEPTED', kind: 'TRANSFER', transferAccountId: 2 }), row(2, { status: 'ACCEPTED' })];

    it('uses the code and row numbers', () => {
        const after = imported([{ ...before[0], status: 'DUPLICATE' }, before[1]]);
        const booked = new ApiError(409, { detail: '…', code: 'TRANSFER_ALREADY_BOOKED', rowNumbers: [2] });
        expect(explainCommitError(booked, before, after)).toEqual({ type: 'transfers', rowIds: [1] });
        const pending = new ApiError(409, { detail: '…', code: 'IMPORT_PENDING_ROWS', rowNumbers: [3] });
        expect(explainCommitError(pending, before, imported([before[0], row(2)]))).toEqual({ type: 'pending', rowIds: [2] });
        const already = new ApiError(409, { detail: '…', code: 'IMPORT_ROWS_ALREADY_IMPORTED', rowNumbers: [3] });
        expect(explainCommitError(already, before, imported(before))).toEqual({ type: 'rows', rowIds: [2] });
        const invalid = new ApiError(400, { detail: 'Row 2: …', code: 'ROW_INVALID', rowNumber: 2 });
        expect(explainCommitError(invalid, before, imported(before))).toEqual({ type: 'rows', rowIds: [1] });
    });

    it('sees a closed import', () => {
        const closed = new ApiError(409, { detail: '…', code: 'IMPORT_NOT_OPEN', importStatus: 'COMMITTED' });
        expect(explainCommitError(closed, before, imported(before))).toEqual({ type: 'closed' });
        expect(explainCommitError(new ApiError(409, { detail: '…' }), before, imported(before, 'DISCARDED'))).toEqual({
            type: 'closed',
        });
    });

    it('falls back to the status diff without a code', () => {
        const after = imported([{ ...before[0], status: 'DUPLICATE' }, before[1]]);
        expect(explainCommitError(new ApiError(409, { detail: 'now duplicates: row 2' }), before, after)).toEqual({
            type: 'transfers',
            rowIds: [1],
        });
        expect(explainCommitError(new ApiError(409, { detail: 'pending: rows 3' }), before, imported([before[0], row(2)]))).toEqual({
            type: 'pending',
            rowIds: [2],
        });
        expect(explainCommitError(new ApiError(409, { detail: 'already in the ledger: skip rows 3' }), before, imported(before))).toEqual({
            type: 'rows',
            rowIds: [2],
        });
    });
});

describe('likeThisOne', () => {
    const same = { merchant: 'bar centrale', kind: 'EXPENSE' } as const;
    it('finds the pending rows of the same merchant and kind, never a possible duplicate', () => {
        const first = row(1, same);
        const rows = [first, row(2, same), row(3, { ...same, status: 'ACCEPTED' }), row(4, { ...same, possibleDuplicate: true }), row(5, { ...same, kind: 'INCOME' }), row(6, { ...same, merchant: 'altro' })];
        expect(likeThisOne(rows, first).map(r => r.id)).toEqual([2]);
    });
    it('finds nothing for a transfer or without a merchant', () => {
        expect(likeThisOne([row(2, { ...same, kind: 'TRANSFER' })], row(1, { ...same, kind: 'TRANSFER' }))).toEqual([]);
        expect(likeThisOne([row(2, { merchant: ' ' })], row(1, { merchant: ' ' }))).toEqual([]);
    });
});
