import { createContext, useContext } from 'react';
import type { Transaction } from '../types/ledger';

export interface QuickAddContextValue {
    /** Opens the transaction form: empty for a new one, or filled to edit `transaction`. */
    open: (transaction?: Transaction) => void;
}

export const QuickAddContext = createContext<QuickAddContextValue | undefined>(undefined);

export function useQuickAdd(): QuickAddContextValue {
    const value = useContext(QuickAddContext);
    if (!value) throw new Error('useQuickAdd must be used inside the authenticated layout');
    return value;
}
