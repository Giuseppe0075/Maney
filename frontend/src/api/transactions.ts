import { api, queryString } from './client';
import type { PageResponse, Transaction, TransactionFilter, TransactionRequest } from '../types/ledger';

export const transactionsApi = {
    /** Newest first. */
    list: (filter: TransactionFilter = {}) =>
        api.get<PageResponse<Transaction>>(`/transactions${queryString({ ...filter })}`),
    get: (id: number) => api.get<Transaction>(`/transactions/${id}`),
    /** BUY/SELL are refused (400): they are recorded as trades. */
    create: (body: TransactionRequest) => api.post<Transaction>('/transactions', body),
    /** 409 on a BUY/SELL transaction. */
    update: (id: number, body: TransactionRequest) => api.put<Transaction>(`/transactions/${id}`, body),
    /** 409 on a BUY/SELL transaction. */
    delete: (id: number) => api.delete(`/transactions/${id}`),
};
