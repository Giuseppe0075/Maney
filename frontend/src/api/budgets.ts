import { api, queryString } from './client';
import type { Budget, BudgetProgress, BudgetRequest } from '../types/planning';

export const budgetsApi = {
    /** The total budget first, then by category name. */
    list: () => api.get<Budget[]>('/budgets'),
    /** Progress of the budgets covering `month` (yyyy-MM, default the current month). */
    progress: (month?: string) => api.get<BudgetProgress>(`/budgets/progress${queryString({ month })}`),
    /** 409 (no code) when another budget of the same category, or another total budget, covers one of its months. */
    create: (body: BudgetRequest) => api.post<Budget>('/budgets', body),
    update: (id: number, body: BudgetRequest) => api.put<Budget>(`/budgets/${id}`, body),
    delete: (id: number) => api.delete(`/budgets/${id}`),
};
