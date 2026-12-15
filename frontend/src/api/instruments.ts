import { api } from './client';
import type { InstrumentExposure } from '../types/analysis';
import type { Instrument, InstrumentAddRequest, InstrumentSettingsRequest } from '../types/investments';

/**
 * The user's instruments. Instruments are shared and server-managed: the user adds one by ISIN and sets only their own
 * tax rate and treatment.
 */
export const instrumentsApi = {
    list: () => api.get<Instrument[]>('/instruments'),
    /**
     * Adds an instrument by ISIN; the server finds the rest (it may still be `pending`). 409 DUPLICATE_ISIN when it is
     * already in the list, 404 INSTRUMENT_NOT_FOUND when no source knows the ISIN, 503 MARKET_DATA_UNAVAILABLE when the
     * sources can't be reached.
     */
    add: (body: InstrumentAddRequest) => api.post<Instrument>('/instruments', body),
    /** Changes the user's own tax settings. */
    updateSettings: (id: number, body: InstrumentSettingsRequest) => api.put<Instrument>(`/instruments/${id}`, body),
    /** Removes it from the user's list only (the shared instrument stays). 409 INSTRUMENT_IN_USE with trades in it. */
    delete: (id: number) => api.delete(`/instruments/${id}`),
    /** Country and sector weights, read-only. */
    exposure: (id: number) => api.get<InstrumentExposure>(`/instruments/${id}/exposure`),
};
