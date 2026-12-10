import { api } from './client';
import type { Instrument, InstrumentCandidate, InstrumentRequest } from '../types/investments';

export const instrumentsApi = {
    list: () => api.get<Instrument[]>('/instruments'),
    create: (body: InstrumentRequest) => api.post<Instrument>('/instruments', body),
    update: (id: number, body: InstrumentRequest) => api.put<Instrument>(`/instruments/${id}`, body),
    delete: (id: number) => api.delete(`/instruments/${id}`),
    /** Searches the price provider by ISIN or name. 503 when the provider is unreachable. */
    lookup: (q: string) => api.get<InstrumentCandidate[]>(`/instruments/lookup?q=${encodeURIComponent(q)}`),
    /** Fetches the quote now. 503 when the provider is unreachable. */
    refresh: (id: number) => api.post<Instrument>(`/instruments/${id}/refresh`),
};
