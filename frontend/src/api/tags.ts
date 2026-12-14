import { api } from './client';
import type { Tag, TagRequest } from '../types/ledger';

/** Tags are created by naming them on a transaction; here they are listed, renamed and deleted. */
export const tagsApi = {
    list: () => api.get<Tag[]>('/tags'),
    /** 409 when another tag already has the name. */
    rename: (id: number, body: TagRequest) => api.put<Tag>(`/tags/${id}`, body),
    delete: (id: number) => api.delete(`/tags/${id}`),
};
