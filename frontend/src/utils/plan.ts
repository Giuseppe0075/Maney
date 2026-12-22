/** The "what if" of the Oggi page. Kept on this device: the server has nowhere to store it. */
import { useSyncExternalStore } from 'react';

export interface Plan {
    /** Euro set aside each month; null: the usual one, from the data. */
    monthly: number | null;
    /** Assumed yearly growth of the invested part and of what is added, in percent. */
    rate: number;
    years: number;
    /** An amount to reach; null for none. */
    goal: number | null;
}

const KEY = 'maney.plan';
export const DEFAULT_PLAN: Plan = { monthly: null, rate: 0, years: 10, goal: null };

function read(): Plan {
    try {
        const saved: unknown = JSON.parse(localStorage.getItem(KEY) ?? 'null');
        return saved && typeof saved === 'object' ? { ...DEFAULT_PLAN, ...(saved as Partial<Plan>) } : DEFAULT_PLAN;
    } catch {
        return DEFAULT_PLAN;
    }
}

let plan = read();
const listeners = new Set<() => void>();

export function setPlan(change: Partial<Plan>) {
    plan = { ...plan, ...change };
    try {
        localStorage.setItem(KEY, JSON.stringify(plan));
    } catch {
        // Private mode: it lasts until the page reloads.
    }
    listeners.forEach(listener => listener());
}

const subscribe = (listener: () => void) => {
    listeners.add(listener);
    return () => listeners.delete(listener);
};

export const usePlan = () => useSyncExternalStore(subscribe, () => plan);
