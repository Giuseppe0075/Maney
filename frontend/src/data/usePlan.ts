import { useCallback, useEffect, useRef } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { projectionApi } from '../api/projection';
import type { ProjectionPlan } from '../types/planning';
import { toast } from '../ui/toast';
import { useApiError } from './useApiError';

const KEY = ['projectionPlan'];
const DEFAULT_PLAN: ProjectionPlan = { monthly: null, rate: 7, years: 10, goal: null };
/** A slider being dragged, or a figure being typed, is saved once it rests. */
const SAVE_AFTER_MS = 600;

/** The assumptions of the projection: what changes shows at once and is saved a moment later. */
export function usePlan(): { plan: ProjectionPlan; change: (change: Partial<ProjectionPlan>) => void } {
    const client = useQueryClient();
    const showError = useApiError();
    const { data } = useQuery({ queryKey: KEY, queryFn: projectionApi.get });
    const waiting = useRef<{ timer: number; plan: ProjectionPlan } | null>(null);

    const save = useCallback(() => {
        const next = waiting.current;
        if (!next) return;
        window.clearTimeout(next.timer);
        waiting.current = null;
        projectionApi.save(next.plan).catch((err: unknown) => {
            const message = showError(err);
            if (message) toast({ kind: 'error', message });
        });
    }, [showError]);
    useEffect(() => save, [save]);

    const change = useCallback(
        (part: Partial<ProjectionPlan>) => {
            // An answer on its way would put the old figures back.
            void client.cancelQueries({ queryKey: KEY });
            const plan = { ...DEFAULT_PLAN, ...client.getQueryData<ProjectionPlan>(KEY), ...part };
            client.setQueryData(KEY, plan);
            if (waiting.current) window.clearTimeout(waiting.current.timer);
            waiting.current = { plan, timer: window.setTimeout(save, SAVE_AFTER_MS) };
        },
        [client, save],
    );
    return { plan: data ?? DEFAULT_PLAN, change };
}
