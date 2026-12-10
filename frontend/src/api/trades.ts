import { api } from './client';
import type { PageResponse } from '../types/ledger';
import type { Holdings, Trade, TradeFilter, TradeRequest } from '../types/investments';

function query(params: Record<string, string | number | boolean | undefined>): string {
    const search = new URLSearchParams();
    for (const [key, value] of Object.entries(params)) {
        if (value !== undefined && value !== '') search.set(key, String(value));
    }
    const text = search.toString();
    return text ? `?${text}` : '';
}

export const tradesApi = {
    /** Newest first. */
    list: (filter: TradeFilter = {}) => api.get<PageResponse<Trade>>(`/trades${query({ ...filter })}`),
    get: (id: number) => api.get<Trade>(`/trades/${id}`),
    create: (body: TradeRequest) => api.post<Trade>('/trades', body),
    update: (id: number, body: TradeRequest) => api.put<Trade>(`/trades/${id}`, body),
    delete: (id: number) => api.delete(`/trades/${id}`),
};

export const holdingsApi = {
    get: (includeClosed: boolean) => api.get<Holdings>(`/holdings${query({ includeClosed })}`),
};
