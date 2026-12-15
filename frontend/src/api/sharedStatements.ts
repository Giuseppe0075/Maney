import { api } from './client';
import type { SharedStatement, UploadKeyStatus } from '../types/bankImport';

/** Statements sent from an iPhone, waiting to be imported or discarded (at most 10, for 7 days). */
export const sharedStatementsApi = {
    /** Newest first. */
    list: () => api.get<SharedStatement[]>('/shared-statements'),
    file: async (id: number) => new File([await api.getFile(`/shared-statements/${id}/content`)], `iphone-${id}.csv`, { type: 'text/csv' }),
    delete: (id: number) => api.delete(`/shared-statements/${id}`),
};

/** The key the iPhone's shortcut sends with each statement. */
export const uploadKeyApi = {
    status: () => api.get<UploadKeyStatus>('/upload-key'),
    /** Creates or replaces it. The answer is the only time the key is shown. */
    create: () => api.post<{ key: string }>('/upload-key'),
    revoke: () => api.delete('/upload-key'),
};
