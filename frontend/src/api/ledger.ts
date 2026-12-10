import { api, apiRequest, TextBody } from './client';
import type { Account, ImportReport } from '../types/ledger';

export const accountsApi = {
    list: () => api.get<Account[]>('/accounts'),
};

export const importApi = {
    /** Sends the "Log Entrate/Uscite" tab as CSV. With dryRun nothing is saved. */
    sheet: (csv: string, dryRun: boolean) =>
        apiRequest<ImportReport>('POST', `/import/sheet?dryRun=${dryRun}`, new TextBody(csv, 'text/csv')),
};
