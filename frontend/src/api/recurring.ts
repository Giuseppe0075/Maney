import { api } from './client';
import type {
    ConfirmRequest,
    DueResponse,
    OccurrenceResponse,
    RecurringTemplate,
    RecurringTemplateRequest,
} from '../types/planning';

export const recurringApi = {
    /** Next due first, finished templates last. */
    list: () => api.get<RecurringTemplate[]>('/recurring'),
    get: (id: number) => api.get<RecurringTemplate>(`/recurring/${id}`),
    create: (body: RecurringTemplateRequest) => api.post<RecurringTemplate>('/recurring', body),
    update: (id: number, body: RecurringTemplateRequest) => api.put<RecurringTemplate>(`/recurring/${id}`, body),
    /** The transactions it created stay. */
    delete: (id: number) => api.delete(`/recurring/${id}`),
    /** Posts the due occurrences of auto-post templates first, then lists what is waiting (oldest first). */
    due: () => api.get<DueResponse>('/recurring/due'),
    /** Idempotent. 409 on a skipped or paused occurrence, or a paused template. */
    confirm: (templateId: number, dueOn: string, overrides?: ConfirmRequest) =>
        api.post<OccurrenceResponse>(`/recurring/due/${templateId}/${dueOn}/confirm`, overrides),
    /** 409 on a recorded occurrence or a paused template. */
    skip: (templateId: number, dueOn: string) =>
        api.post<OccurrenceResponse>(`/recurring/due/${templateId}/${dueOn}/skip`),
};
