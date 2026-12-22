import { useCallback, useLayoutEffect, useRef } from 'react';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { ApiError, errorCode } from '../api/client';

/** A failed call as a form shows it: a general message plus the API's per-field validation messages. */
export interface FormError {
    message: string;
    fieldErrors: Record<string, string>;
}

/**
 * Returns a handler for failed API calls: on 401 it navigates to the login page and returns null, otherwise it returns
 * the message to show (the translated text for the problem's `code`, else its `detail`, followed by the per-field
 * messages if any).
 */
export function useApiError(): (err: unknown) => string | null {
    const toFormError = useFormError();
    return useCallback(
        (err: unknown) => {
            const result = toFormError(err);
            if (!result) return null;
            const fields = Object.entries(result.fieldErrors).map(([field, message]) => `${field}: ${message}`);
            return fields.length > 0 ? `${result.message} (${fields.join('; ')})` : result.message;
        },
        [toFormError],
    );
}

/**
 * Like {@link useApiError}, but keeps the field errors apart so a form can show them next to its fields.
 */
export function useFormError(): (err: unknown) => FormError | null {
    const navigate = useNavigate();
    const { t } = useTranslation();
    // Through refs, so the handler keeps its identity: React Router's navigate changes on every location change and
    // t on every language change, and callers put the handler in effect dependencies (useLoad would refetch).
    const navigateRef = useRef(navigate);
    const tRef = useRef(t);
    useLayoutEffect(() => {
        navigateRef.current = navigate;
        tRef.current = t;
    }, [navigate, t]);
    return useCallback((err: unknown) => {
        const translate = tRef.current;
        if (err instanceof ApiError) {
            if (err.isUnauthorized) {
                navigateRef.current('/login');
                return null;
            }
            if (err.status === 429) return { message: translate('errors.tooMany'), fieldErrors: {} };
            // A known code has a translated message; the English detail is the fallback.
            const code = errorCode(err);
            return { message: code ? translate(`errors.codes.${code}`) : err.message, fieldErrors: err.fieldErrors };
        }
        // fetch() rejects with a TypeError when the server can't be reached (offline, server down).
        if (err instanceof TypeError) return { message: translate('errors.network'), fieldErrors: {} };
        return { message: err instanceof Error ? err.message : translate('errors.generic'), fieldErrors: {} };
    }, []);
}
