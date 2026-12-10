import { useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError } from '../api/client';

/** The problem's `detail`, followed by the per-field validation messages if any. */
export function describeError(err: unknown): string {
    if (err instanceof ApiError) {
        const fields = Object.entries(err.fieldErrors).map(([field, message]) => `${field}: ${message}`);
        return fields.length > 0 ? `${err.message} (${fields.join('; ')})` : err.message;
    }
    return err instanceof Error ? err.message : 'Errore';
}

/**
 * Returns a handler for failed API calls: on 401 it navigates to the login page and returns null, otherwise it returns
 * the message to show.
 */
export function useApiError(): (err: unknown) => string | null {
    const navigate = useNavigate();
    return useCallback(
        (err: unknown) => {
            if (err instanceof ApiError && err.isUnauthorized) {
                navigate('/login');
                return null;
            }
            return describeError(err);
        },
        [navigate],
    );
}
