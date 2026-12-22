import { api } from './client';
import type { ProjectionPlan } from '../types/planning';

export const projectionApi = {
    /** The defaults when nothing was saved. */
    get: () => api.get<ProjectionPlan>('/projection-plan'),
    save: (plan: ProjectionPlan) => api.put<ProjectionPlan>('/projection-plan', plan),
};
