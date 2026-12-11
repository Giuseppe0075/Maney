import { createContext, useContext } from 'react';
import type { Account, Category, Tag } from '../types/ledger';

/**
 * Reference data shared by the authenticated pages (account names, the category tree, tags) and a version that changes
 * whenever transactions, accounts, categories or tags change, so pages showing them reload.
 */
export interface DataContextValue {
    accounts: Account[] | null;
    categories: Category[] | null;
    tags: Tag[] | null;
    /** Why the reference data could not be loaded, if it couldn't. */
    error: string | null;
    version: number;
    /** Call after a change: reloads the reference data and bumps `version`. */
    changed: () => void;
    /** Reloads the reference data (e.g. fresh balances) without signalling a change. */
    refresh: () => void;
}

export const DataContext = createContext<DataContextValue | undefined>(undefined);

export function useData(): DataContextValue {
    const value = useContext(DataContext);
    if (!value) throw new Error('useData must be used inside the authenticated layout');
    return value;
}
