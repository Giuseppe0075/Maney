import { describe, expect, it } from 'vitest';
import type { BankImport, BankImportRow } from '../types/bankImport';
import {
    askedKey,
    isSure,
    isUnsure,
    jevEligible,
    mayAutoOpenQuickReview,
    mergeSuggestions,
    moreOptionsCount,
    nextPendingIndex,
    pendingOrder,
    quickAlternatives,
    rowDetail,
    shouldAutoSuggest,
} from './jev';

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

const imported = (rows: BankImportRow[], overrides: Partial<BankImport> = {}): BankImport => ({
    id: 3,
    accountId: 1,
    fileName: 'x.csv',
    uploadedAt: '2026-12-11T00:00:00Z',
    committedAt: null,
    status: 'REVIEW',
    mappingName: null,
    preset: 'REVOLUT',
    format: 'REVOLUT',
    rowsRead: rows.length,
    rowsSkipped: 0,
    counts: { total: rows.length, pending: rows.length, accepted: 0, skipped: 0, duplicates: 0 },
    assistantAvailable: true,
    errors: [],
    warnings: [],
    reconciliation: null,
    rows,
    ...overrides,
});

const jev = (categoryId: number, probability: number, fit: number): Partial<BankImportRow> => ({
    categoryId,
    suggestionSource: 'JEV',
    suggestionProbability: probability,
    suggestionFit: fit,
    suggestionAlternatives: [{ categoryId: 99, probability: 0.1 }],
});

describe('jevEligible', () => {
    it('asks about pending expenses and incomes that no rule matched', () => {
        expect(jevEligible(row(1))).toBe(true);
        expect(jevEligible(row(1, { kind: 'INCOME', amount: 5, suggestionSource: 'HISTORY' }))).toBe(true);
        expect(jevEligible(row(1, { suggestionSource: 'JEV' }))).toBe(true);
        expect(jevEligible(row(1, { suggestionSource: null }))).toBe(true);
    });

    it('leaves out rows the user decided, in this visit or before', () => {
        expect(jevEligible(row(1, { userDecided: true }))).toBe(false);
        expect(shouldAutoSuggest(imported([row(1, { userDecided: true })]), false)).toBe(false);
    });

    it('leaves out rule rows, transfers and decided rows', () => {
        expect(jevEligible(row(1, { suggestionSource: 'RULE' }))).toBe(false);
        expect(jevEligible(row(1, { kind: 'TRANSFER' }))).toBe(false);
        expect(jevEligible(row(1, { status: 'ACCEPTED' }))).toBe(false);
        expect(jevEligible(row(1, { status: 'DUPLICATE' }))).toBe(false);
    });
});

describe('isSure and isUnsure', () => {
    it("follows the server's flag, not the numbers", () => {
        expect(isSure(row(1, jev(5, 0.4, 0.5)))).toBe(true);
        expect(isSure(row(1, { ...jev(5, 0.95, 0.95), suggestionUnsure: true }))).toBe(false);
    });

    it('is never sure for other sources', () => {
        expect(isSure(row(1, { ...jev(5, 0.9, 0.9), suggestionSource: 'HISTORY' }))).toBe(false);
    });

    it('marks unsure rows only while they are pending', () => {
        expect(isUnsure(row(1, { suggestionUnsure: true }))).toBe(true);
        expect(isUnsure(row(1, { suggestionUnsure: true, status: 'ACCEPTED' }))).toBe(false);
        expect(isUnsure(row(1))).toBe(false);
        expect(isUnsure(row(1, { suggestionUnsure: true, userDecided: true }))).toBe(false);
    });
});

describe('shouldAutoSuggest', () => {
    it('asks once per import when Jev is there and a row would be asked', () => {
        const imp = imported([row(1, { suggestionSource: 'RULE' }), row(2)]);
        expect(shouldAutoSuggest(imp, false)).toBe(true);
        expect(shouldAutoSuggest(imp, true)).toBe(false);
    });

    it('does not ask without a key, outside review, or with nothing to ask', () => {
        expect(shouldAutoSuggest(imported([row(1)], { assistantAvailable: false }), false)).toBe(false);
        expect(shouldAutoSuggest(imported([row(1)], { status: 'COMMITTED' }), false)).toBe(false);
        expect(shouldAutoSuggest(imported([row(1, { suggestionSource: 'RULE' }), row(2, { kind: 'TRANSFER' })]), false)).toBe(false);
    });

    it('keys the browser memory by import', () => {
        expect(askedKey(12)).toBe('maney.jevAsked.12');
    });
});

describe('mergeSuggestions', () => {
    it("takes Jev's category and numbers for untouched pending rows", () => {
        const latest = imported([row(1), row(2, { note: 'mine' })]);
        const fresh = imported([
            row(1, jev(5, 0.8, 0.9)),
            row(2, { ...jev(6, 0.4, 0.5), note: 'mine', suggestionUnsure: true }),
        ]);
        const merged = mergeSuggestions(latest, fresh, new Set());
        expect(merged.rows[0]).toMatchObject(jev(5, 0.8, 0.9));
        expect(merged.rows[1]).toMatchObject({ categoryId: 6, suggestionSource: 'JEV', note: 'mine', suggestionUnsure: true });
    });

    it('keeps the rows the user touched', () => {
        const latest = imported([row(1, { categoryId: 2, suggestionSource: 'HISTORY' }), row(2)]);
        const fresh = imported([row(1, jev(5, 0.8, 0.9)), row(2, jev(6, 0.8, 0.9))]);
        const merged = mergeSuggestions(latest, fresh, new Set([1]));
        expect(merged.rows[0]).toBe(latest.rows[0]);
        expect(merged.rows[1].categoryId).toBe(6);
    });

    it('keeps rows decided or changed in kind since (latest may be newer than the answer)', () => {
        const latest = imported([row(1, { status: 'ACCEPTED', categoryId: 2 }), row(2, { kind: 'TRANSFER' })]);
        const fresh = imported([row(1, jev(5, 0.8, 0.9)), row(2, jev(6, 0.8, 0.9))]);
        const merged = mergeSuggestions(latest, fresh, new Set());
        expect(merged).toBe(latest);
    });

    it('keeps the import as the page holds it, except whether Jev is available', () => {
        const latest = imported([row(1)], { counts: { total: 1, pending: 1, accepted: 0, skipped: 0, duplicates: 0 } });
        const fresh = imported([row(1, jev(5, 0.8, 0.9))], { assistantAvailable: false, fileName: 'other.csv' });
        const merged = mergeSuggestions(latest, fresh, new Set());
        expect(merged.fileName).toBe('x.csv');
        expect(merged.assistantAvailable).toBe(false);
    });

    it('never overwrites a row the user decided (flag on either side)', () => {
        const latest = imported([row(1, { userDecided: true }), row(2), row(3)]);
        const fresh = imported([row(1, jev(5, 0.8, 0.9)), row(2, { ...jev(6, 0.8, 0.9), userDecided: true }), row(3, jev(7, 0.8, 0.9))]);
        const merged = mergeSuggestions(latest, fresh, new Set());
        expect(merged.rows[0]).toBe(latest.rows[0]);
        expect(merged.rows[1]).toBe(latest.rows[1]);
        expect(merged.rows[2].categoryId).toBe(7);
    });

    it('keeps a rule match that landed while Jev was answering', () => {
        const latest = imported([row(1, { categoryId: 3, suggestionSource: 'RULE', suggestedRuleId: 4 }), row(2, { suggestionSource: 'RULE' })]);
        const fresh = imported([row(1, jev(5, 0.8, 0.9)), row(2, { suggestionSource: 'RULE', categoryId: 8, suggestedRuleId: 9 })]);
        const merged = mergeSuggestions(latest, fresh, new Set());
        expect(merged.rows[0]).toBe(latest.rows[0]);
        expect(merged.rows[1]).toMatchObject({ categoryId: 8, suggestedRuleId: 9 });
    });

    it('ignores rows the page does not know', () => {
        const latest = imported([row(1)]);
        const fresh = imported([row(1), row(2, jev(5, 0.8, 0.9))]);
        expect(mergeSuggestions(latest, fresh, new Set()).rows.map(r => r.id)).toEqual([1]);
    });
});

describe('mayAutoOpenQuickReview', () => {
    it('opens only with the editor closed and no edit since the call started', () => {
        expect(mayAutoOpenQuickReview(false, 2, 2)).toBe(true);
        expect(mayAutoOpenQuickReview(true, 2, 2)).toBe(false);
        expect(mayAutoOpenQuickReview(false, 2, 3)).toBe(false);
    });
});

describe('quick review order', () => {
    it('lists the pending rows in table order', () => {
        expect(pendingOrder([row(1), row(2, { status: 'ACCEPTED' }), row(3), row(4, { status: 'SKIPPED' })])).toEqual([1, 3]);
    });

    it('moves to the next pending row, wrapping around, and says when none is left', () => {
        const order = [10, 20, 30, 40];
        const pending = new Set([10, 30]);
        const isPending = (id: number) => pending.has(id);
        expect(nextPendingIndex(order, -1, isPending)).toBe(0);
        expect(nextPendingIndex(order, 0, isPending)).toBe(2);
        expect(nextPendingIndex(order, 2, isPending)).toBe(0);
        pending.delete(10);
        expect(nextPendingIndex(order, 2, isPending)).toBeNull();
        expect(nextPendingIndex([], -1, isPending)).toBeNull();
    });
});

describe('quick review card', () => {
    it('offers up to three alternatives that still exist, none for a transfer', () => {
        const alternatives = [1, 2, 3, 4, 5].map(categoryId => ({ categoryId, probability: 0.1 }));
        const known = (id: number) => id !== 2;
        expect(quickAlternatives(row(1, { suggestionAlternatives: alternatives }), known).map(a => a.categoryId)).toEqual([1, 3, 4]);
        expect(quickAlternatives(row(1, { kind: 'TRANSFER', suggestionAlternatives: alternatives }), known)).toEqual([]);
    });

    it('shows the kind of merchant first, else a counterparty that adds something to the description', () => {
        expect(rowDetail({ description: 'Esselunga', counterparty: 'Esselunga SpA', merchantCategory: 'Grocery stores' })).toBe(
            'Grocery stores',
        );
        expect(rowDetail({ description: 'Transfer', counterparty: 'Mario Rossi', merchantCategory: null })).toBe('Mario Rossi');
        expect(rowDetail({ description: 'Payment to  MARIO rossi', counterparty: 'Mario Rossi', merchantCategory: '  ' })).toBeNull();
        expect(rowDetail({ description: 'Esselunga', counterparty: ' esselunga ', merchantCategory: null })).toBeNull();
        // Without a description the counterparty is already the title.
        expect(rowDetail({ description: null, counterparty: 'Mario Rossi', merchantCategory: null })).toBeNull();
        expect(rowDetail({ description: 'Esselunga', counterparty: null, merchantCategory: null })).toBeNull();
    });

    it('counts the tags and "remember" behind "More options"', () => {
        expect(moreOptionsCount([], false)).toBe(0);
        expect(moreOptionsCount(['trip', 'work'], true)).toBe(3);
    });
});
