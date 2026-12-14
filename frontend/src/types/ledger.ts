export type AccountType = 'CHECKING' | 'SAVINGS' | 'CASH' | 'BROKER' | 'OTHER';

export const ACCOUNT_TYPES: readonly AccountType[] = ['CHECKING', 'SAVINGS', 'CASH', 'BROKER', 'OTHER'];

export interface Account {
    id: number;
    name: string;
    type: AccountType;
    currency: string;
    institution: string | null;
    /** Normalised (upper case, no spaces); recognises transfers from and to this account in bank imports. */
    iban: string | null;
    note: string | null;
    archived: boolean;
    /** Sum of the account's transactions. */
    balance: number;
}

/** Body of `POST /accounts` and `PUT /accounts/{id}`. `archived` is false when omitted. */
export interface AccountRequest {
    name: string;
    type: AccountType;
    /** ISO 4217 code, e.g. EUR. */
    currency: string;
    institution?: string | null;
    /** Normalised by the server (upper case, no spaces; blank → null). 409 IBAN_IN_USE when another account has it. */
    iban?: string | null;
    note?: string | null;
    archived?: boolean | null;
}

/** Body of `POST /accounts/{id}/balance`: "on `date` this account held `balance`". */
export interface BalanceRequest {
    balance: number;
    /** ISO date (yyyy-mm-dd). */
    date: string;
}

/** A top-level category with its subcategories (subcategories have an empty `children`). */
export interface Category {
    id: number;
    name: string;
    emoji: string | null;
    parentId: number | null;
    /** What the user files under the category, in their own words; Jev reads it as the category's description. */
    hint: string | null;
    children: Category[];
}

/** `parentId` null makes a top-level category; otherwise a subcategory of that top-level category. */
export interface CategoryRequest {
    name: string;
    emoji?: string | null;
    parentId?: number | null;
    /** At most 500 characters; blank or null clears it (the update replaces every field). */
    hint?: string | null;
}

export interface Tag {
    id: number;
    name: string;
}

export interface TagRequest {
    name: string;
}

export type TransactionKind = 'EXPENSE' | 'INCOME' | 'TRANSFER' | 'ADJUSTMENT' | 'BUY' | 'SELL';

export const TRANSACTION_KINDS: readonly TransactionKind[] = [
    'EXPENSE',
    'INCOME',
    'TRANSFER',
    'ADJUSTMENT',
    'BUY',
    'SELL',
];

/** BUY/SELL transactions belong to trades: the API refuses to edit or delete them as plain transactions. */
export const isTradeKind = (kind: TransactionKind) => kind === 'BUY' || kind === 'SELL';

/** The English note "Balance set to …" that older versions of `POST /accounts/{id}/balance` wrote on adjustments. */
const GENERATED_ADJUSTMENT_NOTE = /^Balance set to /;

/** The note to show: none for an adjustment whose note was generated (the row is labelled in the user's language). */
export const visibleNote = (transaction: Pick<Transaction, 'kind' | 'note'>): string | null =>
    transaction.kind === 'ADJUSTMENT' && transaction.note != null && GENERATED_ADJUSTMENT_NOTE.test(transaction.note)
        ? null
        : transaction.note;

export interface Transaction {
    id: number;
    /** ISO date (yyyy-mm-dd). */
    date: string;
    kind: TransactionKind;
    /** Always positive; the direction comes from the accounts. */
    amount: number;
    currency: string;
    fromAccountId: number | null;
    toAccountId: number | null;
    categoryId: number | null;
    note: string | null;
    /** Whether it counts as income/expense in reports. */
    counted: boolean;
    tags: string[];
    /** Imported from a file (the sheet, a bank CSV); false for recurring ones. */
    imported: boolean;
    /** Created from a recurring template. */
    recurring: boolean;
    /** The trade that owns a BUY/SELL transaction; null for every other kind. */
    tradeId: number | null;
}

/** One row of `GET /categories/usage`: uses of the category itself (not its subcategories) in the window. */
export interface CategoryUsage {
    categoryId: number;
    count: number;
    /** ISO date (yyyy-mm-dd) of the latest use. */
    lastUsedOn: string;
}

/**
 * EXPENSE uses `fromAccountId`, INCOME `toAccountId`, TRANSFER both, ADJUSTMENT exactly one of them. Tags are created
 * by naming them.
 */
export interface TransactionRequest {
    date: string;
    kind: TransactionKind;
    amount: number;
    fromAccountId?: number | null;
    toAccountId?: number | null;
    categoryId?: number | null;
    note?: string | null;
    counted?: boolean | null;
    tags?: string[];
}

/** Filters of `GET /transactions`, all optional. `categoryId` also matches subcategories; `q` searches the note. */
export interface TransactionFilter {
    from?: string;
    to?: string;
    accountId?: number;
    categoryId?: number;
    tag?: string;
    kind?: TransactionKind;
    q?: string;
    page?: number;
    /** At most 200 (the API clamps larger values). */
    size?: number;
}

/** The API's largest page size for transactions. */
export const MAX_TRANSACTION_PAGE_SIZE = 200;

/** One page of a list endpoint (`PageResponse` on the backend). */
export interface PageResponse<T> {
    items: T[];
    page: number;
    size: number;
    totalItems: number;
    totalPages: number;
}

export interface RowIssue {
    /** Spreadsheet row number. */
    row: number;
    message: string;
}

export interface ImportReport {
    dryRun: boolean;
    rowsRead: number;
    transactions: number;
    duplicates: number;
    /** Rows left out because their category was skipped. */
    skipped: number;
    firstDate: string | null;
    lastDate: string | null;
    newAccounts: string[];
    newCategories: string[];
    accountTotals: { account: string; net: number }[];
    errors: RowIssue[];
    warnings: RowIssue[];
    /** Every category label in the file ("📈 Investimenti" and "📈 Investimenti › PAC") with its row count. */
    categories: { label: string; rows: number }[];
}
