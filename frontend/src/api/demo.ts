import { api } from './client';

export const demoApi = {
    /** Replaces everything in a demo account with fresh made-up data (404 for any other account). */
    reset: () => api.post<void>('/demo/reset'),
};
