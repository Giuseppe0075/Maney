/**
 * Pure logic of the bank import review: filters, local edits laid over the server's rows, batching of the PATCH
 * items, bulk actions, and the client-side rule tester.
 */
import {
    MAX_REMEMBER_PER_BATCH,
    MAX_REVIEW_ITEMS,
    type BankImportRow,
    type BankRowKind,
    type RowReview,
    type RuleMatch,
} from '../types/bankImport';

export type ReviewFilter =
    | 'all'
    | 'pending'
    | 'possibleDuplicates'
    | 'duplicates'
    | 'uncategorized'
    | 'accepted'
    | 'skipped'
    | 'errors';

export const REVIEW_FILTERS: readonly ReviewFilter[] = [
    'pending',
    'possibleDuplicates',
    'duplicates',
    'uncategorized',
    'errors',
    'accepted',
    'skipped',
    'all',
];

/** An expense or income that will be (or may be) booked without a category. */
export const isUncategorized = (row: BankImportRow) =>
    row.kind !== 'TRANSFER' && row.categoryId == null && (row.status === 'PENDING' || row.status === 'ACCEPTED');

/** Whether a row belongs in a filter; `failed` are the rows whose last save was refused. */
export function matchesFilter(row: BankImportRow, filter: ReviewFilter, failed: ReadonlySet<number>): boolean {
    switch (filter) {
        case 'all':
            return true;
        case 'pending':
            return row.status === 'PENDING';
        case 'possibleDuplicates':
            return row.possibleDuplicate;
        case 'duplicates':
            return row.status === 'DUPLICATE';
        case 'uncategorized':
            return isUncategorized(row);
        case 'accepted':
            return row.status === 'ACCEPTED';
        case 'skipped':
            return row.status === 'SKIPPED';
        case 'errors':
            return failed.has(row.id);
    }
}

export function filterCounts(rows: BankImportRow[], failed: ReadonlySet<number>): Record<ReviewFilter, number> {
    const counts = Object.fromEntries(REVIEW_FILTERS.map(f => [f, 0])) as Record<ReviewFilter, number>;
    for (const row of rows) {
        for (const filter of REVIEW_FILTERS) if (matchesFilter(row, filter, failed)) counts[filter]++;
    }
    return counts;
}

/** The kinds that fit the sign: money out is an expense or a transfer, money in an income or a transfer. */
export const kindsFor = (amount: number): BankRowKind[] => (amount < 0 ? ['EXPENSE', 'TRANSFER'] : ['INCOME', 'TRANSFER']);

/** The review item that keeps a row as it is. */
export const reviewOf = (row: BankImportRow): RowReview => ({
    rowId: row.id,
    status: row.status,
    kind: row.kind,
    categoryId: row.categoryId,
    transferAccountId: row.transferAccountId,
    note: row.note,
    tags: row.tags,
});

/** The fields a review changes on a row. */
export type RowChange = Partial<Pick<RowReview, 'status' | 'kind' | 'categoryId' | 'transferAccountId' | 'note' | 'tags'>>;

/**
 * The review item for a change to a row. Switching to a transfer drops the category; switching away from one drops
 * the other account (the server would drop it too).
 */
export function changeRow(row: BankImportRow, change: RowChange, remember = false): RowReview {
    const next: RowReview = { ...reviewOf(row), ...change };
    if (change.kind && change.kind !== row.kind) {
        if (change.kind === 'TRANSFER') next.categoryId = null;
        else next.transferAccountId = null;
    }
    if (remember) next.remember = true;
    return next;
}

/** The server's rows with the edits not saved yet laid over them. */
export function withEdits(rows: BankImportRow[], edits: ReadonlyMap<number, RowReview>): BankImportRow[] {
    if (edits.size === 0) return rows;
    return rows.map(row => {
        const edit = edits.get(row.id);
        if (!edit) return row;
        return {
            ...row,
            status: edit.status,
            kind: edit.kind,
            categoryId: edit.categoryId,
            transferAccountId: edit.kind === 'TRANSFER' ? edit.transferAccountId : null,
            note: edit.note,
            tags: edit.tags ?? [],
        };
    });
}

/**
 * Puts edits that failed to save back under the ones made since (the newer edit of a row wins, but keeps the older
 * one's "remember").
 */
export function mergeBack(
    failed: ReadonlyMap<number, RowReview>,
    newer: ReadonlyMap<number, RowReview>,
): Map<number, RowReview> {
    const merged = new Map(failed);
    for (const [id, edit] of newer) {
        const older = failed.get(id);
        merged.set(id, older?.remember && !edit.remember ? { ...edit, remember: true } : edit);
    }
    return merged;
}

/**
 * Splits review items into PATCH batches: at most `maxRemember` items with `remember` per batch (the API refuses
 * more) and at most `maxItems` items in all. Order is kept.
 */
export function batchReviews(
    items: RowReview[],
    maxRemember = MAX_REMEMBER_PER_BATCH,
    maxItems = MAX_REVIEW_ITEMS,
): RowReview[][] {
    const batches: RowReview[][] = [];
    let current: RowReview[] = [];
    let remembered = 0;
    for (const item of items) {
        const remembers = item.remember === true;
        if (current.length >= maxItems || (remembers && remembered >= maxRemember)) {
            batches.push(current);
            current = [];
            remembered = 0;
        }
        current.push(item);
        if (remembers) remembered++;
    }
    if (current.length > 0) batches.push(current);
    return batches;
}

/** Ready to be accepted as it is: pending, not a possible duplicate, with a category (or a transfer's other account). */
export const readyToAccept = (row: BankImportRow) =>
    row.status === 'PENDING' &&
    !row.possibleDuplicate &&
    (row.kind === 'TRANSFER' ? row.transferAccountId != null : row.categoryId != null);

/** Whether the row can be accepted at all: a transfer needs its other account. */
export const canAccept = (row: BankImportRow) => row.kind !== 'TRANSFER' || row.transferAccountId != null;

/** "Accept all with a category": the review items for every row ready to accept. */
export const acceptReady = (rows: BankImportRow[]): RowReview[] =>
    rows.filter(readyToAccept).map(row => changeRow(row, { status: 'ACCEPTED' }));

/** "Skip duplicates": every pending possible duplicate set to skip. */
export const skipPossibleDuplicates = (rows: BankImportRow[]): RowReview[] =>
    rows.filter(row => row.status === 'PENDING' && row.possibleDuplicate).map(row => changeRow(row, { status: 'SKIPPED' }));

/** "Row 5: money comes in…" (a refused review item): the row number and the reason, or null. */
export function rowProblem(message: string): { rowNumber: number; reason: string } | null {
    const match = /^Row (\d+): ([\s\S]+)$/.exec(message);
    return match ? { rowNumber: Number(match[1]), reason: match[2] } : null;
}

/** The row numbers listed in a conflict ("…: rows 2, 3, 4" or "…: skip 5, 7"), in order, without repeats. */
export function listedRowNumbers(message: string): number[] {
    const colon = message.indexOf(':');
    if (colon < 0) return [];
    const tail = message.slice(colon + 1).split('.')[0];
    const numbers = (tail.match(/\d+/g) ?? []).map(Number);
    return [...new Set(numbers)];
}

/** Ids of rows whose status moved from `before` to DUPLICATE (the commit marked them). */
export function newlyDuplicated(before: BankImportRow[], after: BankImportRow[]): number[] {
    const was = new Map(before.map(r => [r.id, r.status]));
    return after.filter(r => r.status === 'DUPLICATE' && was.get(r.id) !== 'DUPLICATE').map(r => r.id);
}

// --- Rule tester (mirrors the server's matching; see bankimport/service/RuleMatcher.java) ---

/** Lower-case, card-terminal suffixes ("*1234") removed, everything but letters removed, spaces collapsed. */
export function normalizeMerchant(text: string): string {
    return text
        .toLowerCase()
        .replace(/\*\s*\S*\d\S*/g, ' ')
        .replace(/[^\p{L}\s]+/gu, ' ')
        .replace(/\s+/g, ' ')
        .trim();
}

/** Lower-case with spaces collapsed (digits and punctuation kept). */
export const simplifyText = (text: string) => text.toLowerCase().replace(/\s+/g, ' ').trim();

/** Whether a pattern uses back-references (`\1`..`\9`, `\k<name>`), which the server refuses. */
export function hasBackReference(pattern: string): boolean {
    for (let i = 0; i < pattern.length - 1; i++) {
        if (pattern[i] === '\\') {
            const next = pattern[i + 1];
            if ((next >= '1' && next <= '9') || next === 'k') return true;
            i++;
        }
    }
    return false;
}

export type RuleTest = { ok: true; matches: boolean } | { ok: false; error: 'backReference' | 'invalidRegex'; detail?: string };

/**
 * Tests a rule pattern on a text the way the server does. CONTAINS and EQUALS compare case-insensitively and also
 * after merchant normalization. REGEX uses JavaScript's engine (case-insensitive, first 500 characters), whose dialect
 * differs slightly from Java's.
 */
export function testRule(pattern: string, match: RuleMatch, text: string): RuleTest {
    if (match === 'REGEX') {
        if (hasBackReference(pattern)) return { ok: false, error: 'backReference' };
        let regex: RegExp;
        try {
            regex = new RegExp(pattern, 'i');
        } catch (err) {
            return { ok: false, error: 'invalidRegex', detail: err instanceof Error ? err.message : undefined };
        }
        return { ok: true, matches: regex.test(text.slice(0, 500)) };
    }
    const simplePattern = simplifyText(pattern);
    const normalPattern = normalizeMerchant(pattern);
    const simple = simplifyText(text);
    const normal = normalizeMerchant(text);
    const matches =
        match === 'CONTAINS'
            ? (simplePattern !== '' && simple.includes(simplePattern)) || (normalPattern !== '' && normal.includes(normalPattern))
            : (simplePattern !== '' && simple === simplePattern) || (normalPattern !== '' && normal === normalPattern);
    return { ok: true, matches };
}
