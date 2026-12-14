import { api, apiRequest, queryString, TextBody } from './client';
import type { BankImport, BankImportSummary, BankPreset, RowReview, SuggestResponse } from '../types/bankImport';

/** Exactly one of `mappingId` / `preset` (GENERIC is refused: its columns only exist in a saved mapping). */
export interface UploadTarget {
    accountId: number;
    mappingId?: number | null;
    preset?: BankPreset | null;
    fileName?: string | null;
}

export const bankImportsApi = {
    /**
     * Sends the bank's CSV as the raw body (at most 5 MB and 20,000 rows). A picked file is sent byte for byte, so the
     * server reads it as UTF-8 or, when it is not valid UTF-8, as Windows-1252. Returns the import in review.
     */
    upload: (target: UploadTarget, file: Blob | string) =>
        apiRequest<BankImport>(
            'POST',
            `/bank-imports${queryString({
                accountId: target.accountId,
                mappingId: target.mappingId,
                preset: target.preset,
                fileName: target.fileName,
            })}`,
            new TextBody(file, 'text/csv'),
        ),
    /** The history, newest first, without rows. */
    list: () => api.get<BankImportSummary[]>('/bank-imports'),
    get: (id: number) => api.get<BankImport>(`/bank-imports/${id}`),
    /**
     * Replaces the reviewed state of the given rows, all or nothing (1 to 20,000 items, at most 200 with `remember`).
     * Returns the whole import; 409 once it is committed or discarded.
     */
    review: (id: number, rows: RowReview[]) => api.patch<BankImport>(`/bank-imports/${id}/rows`, { rows }),
    /**
     * Asks Jev for a category for the pending expense and income rows no rule matched (at most 500 per call). A row the
     * user changed meanwhile keeps the user's choice. 409 `ASSISTANT_NOT_CONFIGURED` without a key, 409 once the import
     * is committed or discarded.
     */
    suggestCategories: (id: number) => api.post<SuggestResponse>(`/bank-imports/${id}/suggest`),
    /**
     * Books every accepted row. 409 when rows are still pending, when accepted rows reached the ledger meanwhile, or
     * when accepted transfers already have their other side booked (those rows are then saved as DUPLICATE).
     */
    commit: (id: number) => api.post<BankImport>(`/bank-imports/${id}/commit`),
    /** Discards an import in review: it stays in the history as DISCARDED, its rows are deleted. */
    discard: (id: number) => api.delete(`/bank-imports/${id}`),
};
