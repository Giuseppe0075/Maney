import { api, queryString } from './client';
import type { Category, CategoryRequest, CategoryUsage } from '../types/ledger';

export const categoriesApi = {
    /** Top-level categories sorted by name, each with its subcategories. */
    list: () => api.get<Category[]>('/categories'),
    /** Uses by counted transactions of the last `days` days (1 to 366, default 90), most used first. */
    usage: (days?: number) => api.get<CategoryUsage[]>(`/categories/usage${queryString({ days })}`),
    create: (body: CategoryRequest) => api.post<Category>('/categories', body),
    update: (id: number, body: CategoryRequest) => api.put<Category>(`/categories/${id}`, body),
    /** 409 when it has subcategories (`CATEGORY_HAS_SUBCATEGORIES`) or transactions use it (`CATEGORY_IN_USE`). */
    delete: (id: number) => api.delete(`/categories/${id}`),
};
