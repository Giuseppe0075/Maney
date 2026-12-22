import { QueryCache, QueryClient } from '@tanstack/react-query';
import { ApiError } from '../api/client';

let onUnauthorized: () => void = () => undefined;

/** The shell says what to do when a session ends while reading (go to the login page). */
export const setUnauthorizedHandler = (handler: () => void) => {
    onUnauthorized = handler;
};

/**
 * Everything read from the API is kept here while the app is open, so going back to a page shows it at once and
 * refreshes behind. Any write invalidates all of it (`useChanged`): the figures depend on each other, and a missed
 * one would be a wrong number on screen.
 */
export const queryClient = new QueryClient({
    queryCache: new QueryCache({
        onError: err => {
            if (err instanceof ApiError && err.isUnauthorized) onUnauthorized();
        },
    }),
    defaultOptions: {
        queries: {
            staleTime: 30_000,
            retry: (failures, err) => !(err instanceof ApiError && err.status < 500) && failures < 1,
        },
    },
});
