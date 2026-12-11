import { apiRequest, TextBody } from './client';
import type { ImportReport } from '../types/ledger';
import type { PriceImportReport, TradeImportReport } from '../types/investments';
import type { NetWorthImportReport } from '../types/reports';

const csvBody = (csv: string) => new TextBody(csv, 'text/csv');

export const importApi = {
    /**
     * Sends the "Log Entrate/Uscite" tab as CSV. With dryRun nothing is saved. Rows of the categories in
     * skipCategories (labels as the report lists them) are left out.
     */
    sheet: (csv: string, dryRun: boolean, skipCategories: string[] = []) => {
        const params = new URLSearchParams({ dryRun: String(dryRun) });
        skipCategories.forEach(label => params.append('skipCategory', label));
        return apiRequest<ImportReport>('POST', `/import/sheet?${params}`, csvBody(csv));
    },
    /** Sends the "Log Transazioni" tab as CSV; the trades settle on the given cash account, or move no money (null). */
    trades: (csv: string, accountId: number | null, dryRun: boolean) => {
        const params = new URLSearchParams({ dryRun: String(dryRun) });
        if (accountId != null) params.set('accountId', String(accountId));
        return apiRequest<TradeImportReport>('POST', `/import/sheet/trades?${params}`, csvBody(csv));
    },
    /** Price history (`isin,date,close[,currency]`); `overwrite` also replaces manual and sheet closes. */
    prices: (csv: string, dryRun: boolean, overwrite: boolean) =>
        apiRequest<PriceImportReport>('POST', `/import/prices?dryRun=${dryRun}&overwrite=${overwrite}`, csvBody(csv)),
    /** Sends the "Storico Patrimonio" tab as CSV: month-end references and closes. */
    netWorth: (csv: string, dryRun: boolean) =>
        apiRequest<NetWorthImportReport>('POST', `/import/sheet/net-worth?dryRun=${dryRun}`, csvBody(csv)),
};
