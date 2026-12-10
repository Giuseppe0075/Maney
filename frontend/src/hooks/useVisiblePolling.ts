import { useEffect } from 'react';

/** How often pages showing quotes reload them. */
export const QUOTE_REFRESH_MS = 60_000;

/**
 * Calls `callback` now and then every `intervalMs`, but only while the tab is visible; when the tab becomes visible
 * again it calls it at once. The backend refreshes prices only when someone asks, so this is what keeps them moving.
 * Pass a memoized callback: a new one restarts the polling (and calls it immediately).
 */
export function useVisiblePolling(callback: () => unknown, intervalMs: number): void {
    useEffect(() => {
        let timer: number | undefined;
        const stop = () => {
            if (timer !== undefined) window.clearInterval(timer);
            timer = undefined;
        };
        const start = () => {
            stop();
            callback();
            timer = window.setInterval(() => callback(), intervalMs);
        };
        const onVisibility = () => (document.visibilityState === 'visible' ? start() : stop());
        onVisibility();
        document.addEventListener('visibilitychange', onVisibility);
        return () => {
            stop();
            document.removeEventListener('visibilitychange', onVisibility);
        };
    }, [callback, intervalMs]);
}
