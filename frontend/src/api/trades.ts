import { api, queryString } from './client';
import type { PageResponse } from '../types/ledger';
import type { Holdings, Trade, TradeFilter, TradeRequest } from '../types/investments';

export const tradesApi = {
    /** Newest first. */
    list: (filter: TradeFilter = {}) => api.get<PageResponse<Trade>>(`/trades${queryString({ ...filter })}`),
    get: (id: number) => api.get<Trade>(`/trades/${id}`),
    create: (body: TradeRequest) => api.post<Trade>('/trades', body),
    update: (id: number, body: TradeRequest) => api.put<Trade>(`/trades/${id}`, body),
    delete: (id: number) => api.delete(`/trades/${id}`),
};

export const holdingsApi = {
    get: (includeClosed: boolean) => api.get<Holdings>(`/holdings${queryString({ includeClosed })}`),
};
