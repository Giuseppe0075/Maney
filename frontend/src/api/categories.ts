import { api } from './client';
import type { Category, CategoryRequest } from '../types/ledger';

export const categoriesApi = {
    /** Top-level categories sorted by name, each with its subcategories. */
    list: () => api.get<Category[]>('/categories'),
    create: (body: CategoryRequest) => api.post<Category>('/categories', body),
    update: (id: number, body: CategoryRequest) => api.put<Category>(`/categories/${id}`, body),
    /** 409 when it has subcategories or transactions use it. */
    delete: (id: number) => api.delete(`/categories/${id}`),
};
