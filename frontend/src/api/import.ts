import { apiRequest, TextBody } from './client';
import type { ImportReport } from '../types/ledger';
import type { TradeImportReport } from '../types/investments';

export const importApi = {
    /**
     * Sends the "Log Entrate/Uscite" tab as CSV. With dryRun nothing is saved. Rows of the categories in
     * skipCategories (labels as the report lists them) are left out.
     */
    sheet: (csv: string, dryRun: boolean, skipCategories: string[] = []) => {
        const params = new URLSearchParams({ dryRun: String(dryRun) });
        skipCategories.forEach(label => params.append('skipCategory', label));
        return apiRequest<ImportReport>('POST', `/import/sheet?${params}`, new TextBody(csv, 'text/csv'));
    },
    /** Sends the "Log Transazioni" tab as CSV; the trades settle on the given cash account, or move no money (null). */
    trades: (csv: string, accountId: number | null, dryRun: boolean) => {
        const params = new URLSearchParams({ dryRun: String(dryRun) });
        if (accountId != null) params.set('accountId', String(accountId));
        return apiRequest<TradeImportReport>('POST', `/import/sheet/trades?${params}`, new TextBody(csv, 'text/csv'));
    },
};
