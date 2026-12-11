import { apiRequest, TextBody } from './client';
import type { ImportReport } from '../types/ledger';
import type { PriceImportReport, TradeImportReport } from '../types/investments';
import type { NetWorthImportReport } from '../types/reports';

const csvBody = (csv: string) => new TextBody(csv, 'text/csv');

export const importApi = {
    /** Sends the "Log Entrate/Uscite" tab as CSV. With dryRun nothing is saved. */
    sheet: (csv: string, dryRun: boolean) =>
        apiRequest<ImportReport>('POST', `/import/sheet?dryRun=${dryRun}`, csvBody(csv)),
    /** Sends the "Log Transazioni" tab as CSV; the trades settle on the given cash account. */
    trades: (csv: string, accountId: number, dryRun: boolean) =>
        apiRequest<TradeImportReport>(
            'POST',
            `/import/sheet/trades?accountId=${accountId}&dryRun=${dryRun}`,
            csvBody(csv),
        ),
    /** Price history (`isin,date,close[,currency]`); `overwrite` also replaces manual and sheet closes. */
    prices: (csv: string, dryRun: boolean, overwrite: boolean) =>
        apiRequest<PriceImportReport>('POST', `/import/prices?dryRun=${dryRun}&overwrite=${overwrite}`, csvBody(csv)),
    /** Sends the "Storico Patrimonio" tab as CSV: month-end references and closes. */
    netWorth: (csv: string, dryRun: boolean) =>
        apiRequest<NetWorthImportReport>('POST', `/import/sheet/net-worth?dryRun=${dryRun}`, csvBody(csv)),
};
