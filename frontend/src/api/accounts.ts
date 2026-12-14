import { api } from './client';
import type { Account, AccountRequest, BalanceRequest } from '../types/ledger';

export const accountsApi = {
    /** Open accounts first, then archived ones, each with its current balance. */
    list: () => api.get<Account[]>('/accounts'),
    get: (id: number) => api.get<Account>(`/accounts/${id}`),
    create: (body: AccountRequest) => api.post<Account>('/accounts', body),
    update: (id: number, body: AccountRequest) => api.put<Account>(`/accounts/${id}`, body),
    /** 409 when the account has transactions: archive it instead. */
    delete: (id: number) => api.delete(`/accounts/${id}`),
    /** Adds an adjustment so that the balance at the end of `date` is `balance`. */
    setBalance: (id: number, body: BalanceRequest) => api.post<Account>(`/accounts/${id}/balance`, body),
};
