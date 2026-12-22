import { createContext, useContext } from 'react';
import type { Trade, TradeSide } from '../types/investments';
import type { Transaction } from '../types/ledger';
import type { RecurringTemplate, RecurringTemplateRequest } from '../types/planning';

/** What the composer opens with. */
export type Draft =
    | { type: 'movement'; edit?: Transaction; kind?: 'EXPENSE' | 'INCOME' | 'TRANSFER'; amount?: number; note?: string; date?: string; categoryId?: number }
    | { type: 'trade'; edit?: Trade; instrumentId?: number; side?: TradeSide }
    | { type: 'recurring'; edit?: RecurringTemplate; draft?: RecurringTemplateRequest; draftFrom?: string };

export interface Compose {
    open: (draft?: Draft) => void;
    palette: () => void;
}

export const ComposeContext = createContext<Compose | undefined>(undefined);

/** Opens the forms that are reachable from everywhere: a movement, a trade, something recurring. */
export function useCompose(): Compose {
    const value = useContext(ComposeContext);
    if (!value) throw new Error('useCompose must be used inside the shell');
    return value;
}
