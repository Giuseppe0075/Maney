import { api } from './client';
import type { ExposureSourceRequest, InstrumentExposure, InstrumentExposureRequest } from '../types/analysis';
import type { Instrument, InstrumentCandidate, InstrumentRequest, PriceHistoryLoad } from '../types/investments';

export const instrumentsApi = {
    list: () => api.get<Instrument[]>('/instruments'),
    create: (body: InstrumentRequest) => api.post<Instrument>('/instruments', body),
    update: (id: number, body: InstrumentRequest) => api.put<Instrument>(`/instruments/${id}`, body),
    delete: (id: number) => api.delete(`/instruments/${id}`),
    /** Searches the price provider by ISIN or name. 503 when the provider is unreachable. */
    lookup: (q: string) => api.get<InstrumentCandidate[]>(`/instruments/lookup?q=${encodeURIComponent(q)}`),
    /** Fetches the quote now. 503 when the provider is unreachable. */
    refresh: (id: number) => api.post<Instrument>(`/instruments/${id}/refresh`),
    /**
     * Loads the daily price history from justETF; existing prices are kept. Can take several seconds. 503 when justETF
     * is unreachable or market data is off, 409 when the price provider has no history source.
     */
    loadHistory: (id: number) => api.post<PriceHistoryLoad>(`/instruments/${id}/history`),
    /** Country and sector weights (empty lists when none were typed). */
    exposure: (id: number) => api.get<InstrumentExposure>(`/instruments/${id}/exposure`),
    /** Replaces both lists; 400 with EXPOSURE_KEY or EXPOSURE_TOTAL, 409 EXPOSURE_LINKED while linked to a page. */
    saveExposure: (id: number, body: InstrumentExposureRequest) =>
        api.put<InstrumentExposure>(`/instruments/${id}/exposure`, body),
    /**
     * Links the fund page and replaces the weights with what it reads; nothing is saved on failure. 400
     * EXPOSURE_SOURCE_URL or EXPOSURE_ISIN_MISMATCH (`pageIsin`), 503 EXPOSURE_FETCH, 503 without code when market
     * data is disabled.
     */
    linkExposureSource: (id: number, body: ExposureSourceRequest) =>
        api.put<InstrumentExposure>(`/instruments/${id}/exposure-source`, body),
    /** Removes the link and keeps the weights, editable again. */
    unlinkExposureSource: (id: number) => api.delete<InstrumentExposure>(`/instruments/${id}/exposure-source`),
    /** Reads the page now. 503 EXPOSURE_FETCH (the failure is also recorded on the link), 429 within a minute of the last. */
    refreshExposureSource: (id: number) => api.post<InstrumentExposure>(`/instruments/${id}/exposure-source/refresh`),
};
