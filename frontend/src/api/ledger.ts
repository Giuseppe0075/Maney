import { api, apiRequest, TextBody } from './client';
import type { Account, ImportReport } from '../types/ledger';
import type { TradeImportReport } from '../types/investments';

export const accountsApi = {
    list: () => api.get<Account[]>('/accounts'),
};

export const importApi = {
    /** Sends the "Log Entrate/Uscite" tab as CSV. With dryRun nothing is saved. */
    sheet: (csv: string, dryRun: boolean) =>
        apiRequest<ImportReport>('POST', `/import/sheet?dryRun=${dryRun}`, new TextBody(csv, 'text/csv')),
    /** Sends the "Log Transazioni" tab as CSV; the trades settle on the given cash account. */
    trades: (csv: string, accountId: number, dryRun: boolean) =>
        apiRequest<TradeImportReport>(
            'POST',
            `/import/sheet/trades?accountId=${accountId}&dryRun=${dryRun}`,
            new TextBody(csv, 'text/csv'),
        ),
};
