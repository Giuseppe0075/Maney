/**
 * The only place that talks HTTP to the backend.
 *
 * - Same origin: requests go to `/api/...` (Vite proxies them to Spring Boot in development).
 * - Session cookie auth: the browser sends the SESSION cookie automatically.
 * - CSRF: for state-changing requests the XSRF-TOKEN cookie is echoed in the X-XSRF-TOKEN header.
 * - Errors: non-2xx responses become an {@link ApiError} built from the RFC 9457 problem body.
 */

import { isErrorCode, type ErrorCode } from '../types/errors';

const API_BASE = import.meta.env.VITE_API_BASE ?? '/api';
const XSRF_COOKIE = 'XSRF-TOKEN';
const XSRF_HEADER = 'X-XSRF-TOKEN';

/** Error body returned by the backend (RFC 9457 problem details). */
export interface ProblemDetail {
    title?: string;
    status?: number;
    detail?: string;
    /** Machine-readable reason, e.g. `CATEGORY_IN_USE` (table in docs/phase-2-frontend.md). */
    code?: string;
    fieldErrors?: Record<string, string>;
    /** Extra properties some problems carry (e.g. the bank import's row numbers). */
    [property: string]: unknown;
}

export class ApiError extends Error {
    readonly status: number;
    readonly code: string | null;
    readonly fieldErrors: Record<string, string>;
    /** The whole problem body, for the properties a caller knows about. */
    readonly problem: ProblemDetail;

    constructor(status: number, problem: ProblemDetail) {
        super(problem.detail ?? problem.title ?? `Request failed with status ${status}`);
        this.name = 'ApiError';
        this.status = status;
        this.code = problem.code ?? null;
        this.fieldErrors = problem.fieldErrors ?? {};
        this.problem = problem;
    }

    get isUnauthorized(): boolean {
        return this.status === 401;
    }
}

/** The known machine-readable reason of a failed call, or null (not an API error, no code, or a code we don't know). */
export function errorCode(err: unknown): ErrorCode | null {
    return err instanceof ApiError && isErrorCode(err.code) ? err.code : null;
}

type Method = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

function readCookie(name: string): string | null {
    const match = document.cookie.split('; ').find(row => row.startsWith(`${name}=`));
    return match ? decodeURIComponent(match.slice(name.length + 1)) : null;
}

async function xsrfToken(): Promise<string | null> {
    const existing = readCookie(XSRF_COOKIE);
    if (existing) return existing;
    // The backend sets the cookie on this call.
    await fetch(`${API_BASE}/csrf`, { credentials: 'same-origin' });
    return readCookie(XSRF_COOKIE);
}

async function parseProblem(response: Response): Promise<ProblemDetail> {
    try {
        return (await response.json()) as ProblemDetail;
    } catch {
        return { status: response.status, title: response.statusText };
    }
}

/**
 * Text bodies (e.g. CSV) are sent as they are; anything else as JSON. A Blob (a picked file) is sent byte for byte, so
 * the server can work out its encoding itself.
 */
export class TextBody {
    readonly text: string | Blob;
    readonly contentType: string;

    constructor(text: string | Blob, contentType: string) {
        this.text = text;
        this.contentType = contentType;
    }
}

async function send(method: Method, path: string, body?: unknown): Promise<Response> {
    const headers: Record<string, string> = { Accept: 'application/json' };
    if (body instanceof TextBody) headers['Content-Type'] = body.contentType;
    else if (body !== undefined) headers['Content-Type'] = 'application/json';
    if (method !== 'GET') {
        const token = await xsrfToken();
        if (token) headers[XSRF_HEADER] = token;
    }

    const response = await fetch(`${API_BASE}${path}`, {
        method,
        headers,
        credentials: 'same-origin',
        body: body === undefined ? undefined : body instanceof TextBody ? body.text : JSON.stringify(body),
    });

    if (!response.ok) {
        throw new ApiError(response.status, await parseProblem(response));
    }
    return response;
}

export async function apiRequest<T>(method: Method, path: string, body?: unknown): Promise<T> {
    const response = await send(method, path, body);
    if (response.status === 204) {
        return undefined as T;
    }
    return (await response.json()) as T;
}

/** `?a=1&b=x` from the defined, non-empty values; an empty string when there are none. */
export function queryString(params: Record<string, string | number | boolean | null | undefined>): string {
    const search = new URLSearchParams();
    for (const [key, value] of Object.entries(params)) {
        if (value !== undefined && value !== null && value !== '') search.set(key, String(value));
    }
    const text = search.toString();
    return text ? `?${text}` : '';
}

export const api = {
    get: <T>(path: string) => apiRequest<T>('GET', path),
    /** A file, byte for byte. */
    getFile: async (path: string): Promise<Blob> => (await send('GET', path)).blob(),
    post: <T>(path: string, body?: unknown) => apiRequest<T>('POST', path, body),
    put: <T>(path: string, body?: unknown) => apiRequest<T>('PUT', path, body),
    patch: <T>(path: string, body?: unknown) => apiRequest<T>('PATCH', path, body),
    /** Most deletes answer 204; a few return the resource as it is afterwards. */
    delete: <T = void>(path: string) => apiRequest<T>('DELETE', path),
};
