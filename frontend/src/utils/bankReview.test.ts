import { describe, expect, it } from 'vitest';
import type { BankImportRow, RowReview } from '../types/bankImport';
import {
    acceptReady,
    batchReviews,
    changeRow,
    filterCounts,
    listedRowNumbers,
    matchesFilter,
    mergeBack,
    newlyDuplicated,
    normalizeMerchant,
    rowProblem,
    skipPossibleDuplicates,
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
    duplicateOf: null,
    otherSideImportId: null,
    otherSideRowId: null,
    possibleDuplicate: false,
    transactionId: null,
    merchant: `shop`,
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
    ];

    it('counts each filter', () => {
        expect(filterCounts(rows, new Set([2]))).toEqual({
            all: 8,
            pending: 4,
            possibleDuplicates: 1,
            duplicates: 1,
            // Pending or accepted expenses/incomes without a category; transfers never have one.
            uncategorized: 3,
            accepted: 2,
            skipped: 1,
            errors: 1,
        });
    });

    it('treats skipped and duplicate rows as not uncategorized', () => {
        expect(matchesFilter(rows[5], 'uncategorized', new Set())).toBe(false);
        expect(matchesFilter(rows[2], 'uncategorized', new Set())).toBe(false);
        expect(matchesFilter(rows[7], 'uncategorized', new Set())).toBe(true);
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
