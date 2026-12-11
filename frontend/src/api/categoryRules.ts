import { api } from './client';
import type { CategoryRule, CategoryRuleRequest } from '../types/bankImport';

export const categoryRulesApi = {
    /** In the order they are tried: priority (higher first), then hits. */
    list: () => api.get<CategoryRule[]>('/category-rules'),
    /** 400 on an invalid REGEX (or one with back-references); 409 when the same match, pattern and kind exist. */
    create: (body: CategoryRuleRequest) => api.post<CategoryRule>('/category-rules', body),
    update: (id: number, body: CategoryRuleRequest) => api.put<CategoryRule>(`/category-rules/${id}`, body),
    delete: (id: number) => api.delete(`/category-rules/${id}`),
};
