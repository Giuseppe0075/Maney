/**
 * Bank CSV import (Phase 5): mappings, imports in review, staged rows and category rules. Shapes follow the backend's
 * `bankimport/dto` records; see docs/phase-5-bank-import.md.
 */

/** Built-in ways to read a bank export. GENERIC has no settings: the user maps the columns in a saved mapping. */
export type BankPreset = 'REVOLUT' | 'GENERIC';

export type BankImportStatus = 'REVIEW' | 'COMMITTED' | 'DISCARDED';

export type RowStatus = 'PENDING' | 'ACCEPTED' | 'SKIPPED' | 'DUPLICATE';

/** The kinds a bank row can become. */
export type BankRowKind = 'EXPENSE' | 'INCOME' | 'TRANSFER';

export type SuggestionSource = 'RULE' | 'HISTORY' | 'NONE';

export type RuleMatch = 'CONTAINS' | 'EQUALS' | 'REGEX';

export const RULE_MATCHES: readonly RuleMatch[] = ['CONTAINS', 'EQUALS', 'REGEX'];

/**
 * How to read a bank's CSV. Columns are named by their header text (case-insensitive). Either `amountColumn` or
 * `debitColumn`/`creditColumn` is set. `headerRow` is 1-based and counts records (blank lines are ignored).
 * `dateFormat` is a Java `DateTimeFormatter` pattern.
 */
export interface MappingSettings {
    delimiter: string;
    decimalSeparator: '.' | ',';
    dateFormat: string;
    headerRow: number | null;
    dateColumn: string;
    amountColumn: string | null;
    debitColumn: string | null;
    creditColumn: string | null;
    descriptionColumn: string | null;
    counterpartyColumn: string | null;
    currencyColumn: string | null;
    feeColumn: string | null;
    stateColumn: string | null;
    skipStates: string[] | null;
    keepStates: string[] | null;
    externalIdColumn: string | null;
    balanceColumn: string | null;
    invertSign: boolean | null;
}

export interface BankMapping {
    id: number;
    name: string;
    /** The account the mapping is usually used for. */
    accountId: number | null;
    preset: BankPreset | null;
    settings: MappingSettings;
}

export interface BankMappingRequest {
    name: string;
    accountId?: number | null;
    preset?: BankPreset | null;
    settings: MappingSettings;
}

export interface PresetInfo {
    preset: BankPreset;
    /** Null for GENERIC. */
    settings: MappingSettings | null;
}

/** Staged rows by status. */
export interface ImportCounts {
    total: number;
    pending: number;
    accepted: number;
    skipped: number;
    duplicates: number;
}

/** A problem found while reading the file; `row` is the CSV record number (the header is 1 when it is the first line). */
export interface RowError {
    row: number;
    message: string;
    warning: boolean | null;
}

/**
 * The statement's closing balance on `date`. After the commit `maneyBalance` is the account's balance at the end of
 * that date and `difference` = statement − Maney; both are null before.
 */
export interface Reconciliation {
    statementBalance: number;
    /** ISO date. */
    date: string;
    maneyBalance: number | null;
    difference: number | null;
}

export interface BankImportRow {
    id: number;
    rowNumber: number;
    /** ISO date. */
    date: string;
    /** Signed: negative leaves the account. */
    amount: number;
    currency: string;
    description: string | null;
    counterparty: string | null;
    externalId: string | null;
    status: RowStatus;
    kind: BankRowKind;
    categoryId: number | null;
    transferAccountId: number | null;
    note: string | null;
    tags: string[];
    suggestionSource: SuggestionSource | null;
    suggestedRuleId: number | null;
    /** The ledger transaction this row probably repeats (hand-entered, already imported, or a transfer's other side). */
    duplicateOf: number | null;
    /** A transfer row of another import in review that is probably this row's other side. */
    otherSideImportId: number | null;
    otherSideRowId: number | null;
    /** A match is there and the row is not already DUPLICATE. */
    possibleDuplicate: boolean;
    /** The transaction the commit created. */
    transactionId: number | null;
    /** The normalized text a "remember" rule would use. */
    merchant: string;
}

interface BankImportBase {
    id: number;
    accountId: number;
    fileName: string | null;
    uploadedAt: string;
    committedAt: string | null;
    status: BankImportStatus;
    mappingName: string | null;
    preset: BankPreset | null;
    rowsRead: number;
    rowsSkipped: number;
    counts: ImportCounts;
}

/** An import in the history list, without its rows. */
export interface BankImportSummary extends BankImportBase {
    errorCount: number;
}

export interface BankImport extends BankImportBase {
    errors: RowError[];
    warnings: RowError[];
    reconciliation: Reconciliation | null;
    rows: BankImportRow[];
}

/** One item of `PATCH /bank-imports/{id}/rows`: it replaces the row's reviewed state (null clears). */
export interface RowReview {
    rowId: number;
    status: RowStatus;
    kind: BankRowKind;
    categoryId: number | null;
    transferAccountId: number | null;
    note: string | null;
    tags: string[] | null;
    /** Save "merchant → category" as a rule (needs a category and kind EXPENSE or INCOME). */
    remember?: boolean | null;
}

export interface CategoryRule {
    id: number;
    pattern: string;
    match: RuleMatch;
    categoryId: number;
    /** EXPENSE, INCOME or null (both). */
    kind: 'EXPENSE' | 'INCOME' | null;
    priority: number;
    hits: number;
    lastUsedAt: string | null;
}

export interface CategoryRuleRequest {
    pattern: string;
    match: RuleMatch;
    categoryId: number;
    kind?: 'EXPENSE' | 'INCOME' | null;
    /** −1000..1000, default 0; higher is tried first. */
    priority?: number | null;
}

/** The API's limits (docs/phase-5-bank-import.md). */
export const MAX_UPLOAD_BYTES = 5 * 1024 * 1024;
export const MAX_REMEMBER_PER_BATCH = 200;
export const MAX_REVIEW_ITEMS = 20_000;
/** Limits of one review item (RowReview.java): note length, tags per row, tag length. */
export const MAX_NOTE_LENGTH = 255;
export const MAX_TAGS = 20;
export const MAX_TAG_LENGTH = 50;
