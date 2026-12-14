import { useCallback, useEffect, useRef, useState } from 'react';
import { useApiError } from './useApiError';
import { QUOTE_REFRESH_MS, useVisiblePolling } from './useVisiblePolling';

export interface Polled<T> {
    /** The last successful answer; kept while reloading and after a failed reload. */
    data: T | null;
    error: string | null;
    /** When the last answer (or failure) arrived, for "updated 3 minutes ago". */
    now: number;
    reload: () => void;
}

/**
 * Loads data that carries live quotes: now, every 60 s while the tab is visible (that is what makes the backend
 * refresh stale prices), and again whenever `version` changes (e.g. after a quick-add). Pass a memoized loader: a new
 * one restarts the polling. A 401 navigates to the login page; answers older than the latest request are ignored.
 */
export function usePolledLoad<T>(loader: () => Promise<T>, version = 0): Polled<T> {
    const [data, setData] = useState<T | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [now, setNow] = useState(() => Date.now());
    const requestSeq = useRef(0);
    const onApiError = useApiError();

    const load = useCallback(async () => {
        const seq = ++requestSeq.current;
        try {
            const result = await loader();
            if (seq !== requestSeq.current) return; // a newer request is in flight
            setData(result);
            setError(null);
        } catch (err) {
            const message = onApiError(err);
            if (seq === requestSeq.current && message) setError(message);
        } finally {
            if (seq === requestSeq.current) setNow(Date.now());
        }
    }, [loader, onApiError]);

    useVisiblePolling(load, QUOTE_REFRESH_MS);

    // Data changed elsewhere: reload now (the polling keeps its rhythm).
    const seenVersion = useRef(version);
    useEffect(() => {
        if (seenVersion.current === version) return;
        seenVersion.current = version;
        void load();
    }, [version, load]);

    const reload = useCallback(() => void load(), [load]);
    return { data, error, now, reload };
}
