export type AccountType = 'CHECKING' | 'SAVINGS' | 'CASH' | 'BROKER' | 'OTHER';

export interface Account {
    id: number;
    name: string;
    type: AccountType;
    currency: string;
    institution: string | null;
    note: string | null;
    archived: boolean;
    /** Sum of the account's transactions. */
    balance: number;
}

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
    firstDate: string | null;
    lastDate: string | null;
    newAccounts: string[];
    newCategories: string[];
    accountTotals: { account: string; net: number }[];
    errors: RowIssue[];
    warnings: RowIssue[];
}
