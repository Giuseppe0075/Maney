import { useCallback, useEffect, useState } from 'react';
import { useApiError } from './useApiError';

interface Result<T> {
    loader: () => Promise<T>;
    version: number;
    data: T | null;
    error: string | null;
}

export interface Loaded<T> {
    /** The last successful result; kept while reloading and after a failed reload. */
    data: T | null;
    error: string | null;
    /** True until the current loader (and version) has answered. */
    loading: boolean;
    reload: () => void;
}

/**
 * Runs `loader` now and again whenever it changes (pass a memoized function) or `reload()` is called. A 401 navigates
 * to the login page; other failures become `error`. Answers that arrive after a newer request started are ignored.
 */
export function useLoad<T>(loader: () => Promise<T>): Loaded<T> {
    const onApiError = useApiError();
    const [version, setVersion] = useState(0);
    const [result, setResult] = useState<Result<T> | null>(null);

    useEffect(() => {
        let cancelled = false;
        loader().then(
            data => {
                if (!cancelled) setResult({ loader, version, data, error: null });
            },
            err => {
                const message = onApiError(err);
                if (!cancelled && message !== null) {
                    setResult(previous => ({ loader, version, data: previous?.data ?? null, error: message }));
                }
            },
        );
        return () => {
            cancelled = true;
        };
    }, [loader, version, onApiError]);

    const reload = useCallback(() => setVersion(v => v + 1), []);
    const current = result !== null && result.loader === loader && result.version === version;
    return {
        data: result?.data ?? null,
        error: current ? result.error : null,
        loading: !current,
        reload,
    };
}
