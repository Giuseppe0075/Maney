import { useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../api/client';

/** A failed call as a form shows it: a general message plus the API's per-field validation messages. */
export interface FormError {
    message: string;
    fieldErrors: Record<string, string>;
}

/**
 * Returns a handler for failed API calls: on 401 it navigates to the login page and returns null, otherwise it returns
 * the message to show (the problem's `detail`, followed by the per-field messages if any).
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
    return useCallback(
        (err: unknown) => {
            if (err instanceof ApiError) {
                if (err.isUnauthorized) {
                    navigate('/login');
                    return null;
                }
                if (err.status === 429) return { message: t('errors.tooMany'), fieldErrors: {} };
                return { message: err.message, fieldErrors: err.fieldErrors };
            }
            // fetch() rejects with a TypeError when the server can't be reached (offline, server down).
            if (err instanceof TypeError) return { message: t('errors.network'), fieldErrors: {} };
            return { message: err instanceof Error ? err.message : t('errors.generic'), fieldErrors: {} };
        },
        [navigate, t],
    );
}
