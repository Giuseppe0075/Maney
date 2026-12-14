import { api, queryString } from './client';
import type { Allocation, AllocationTargets, AllocationTargetsRequest } from '../types/planning';

export const allocationApi = {
    /** Current vs target weights; `amount` asks how to split a contribution. Triggers the on-demand price refresh. */
    get: (amount?: number | null) => api.get<Allocation>(`/allocation${queryString({ amount })}`),
    targets: () => api.get<AllocationTargets>('/allocation/targets'),
    /** Replaces the whole set (an empty list clears it); 400 unless the keys are of one level and sum to 100. */
    replaceTargets: (body: AllocationTargetsRequest) => api.put<AllocationTargets>('/allocation/targets', body),
};
