import { api } from './client';
import type { DashboardLayout, DashboardLayoutResponse } from '../types/dashboard';

export const dashboardApi = {
    /** The saved layout, or null when the user follows the default one. */
    get: () => api.get<DashboardLayoutResponse>('/dashboard/layout').then(response => response.layout),
    /** Replaces the saved layout; answers with it. */
    save: (layout: DashboardLayout) =>
        api.put<DashboardLayoutResponse>('/dashboard/layout', layout).then(response => response.layout),
    /** Deletes the saved layout: back to the default one. */
    reset: () => api.delete('/dashboard/layout'),
};
