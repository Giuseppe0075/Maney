import { useSyncExternalStore } from 'react';

function useMedia(query: string): boolean {
    return useSyncExternalStore(
        listener => {
            const media = window.matchMedia(query);
            media.addEventListener('change', listener);
            return () => media.removeEventListener('change', listener);
        },
        () => window.matchMedia(query).matches,
    );
}

/** Below the `md` breakpoint (styles.css): the phone layout with the dock. */
export const useIsPhone = () => useMedia('(max-width: 55.99rem)');
export const useReducedMotion = () => useMedia('(prefers-reduced-motion: reduce)');
export const useCanHover = () => useMedia('(hover: hover)');
