import { ApiError } from '../api/client';
import type { PriceHistoryLoad } from '../types/investments';

/** How a history load is reported: an i18n key under `instruments.history` and the values it needs besides the name. */
export type PriceHistoryMessage =
    | { key: 'loaded'; count: number; from: string; to: string }
    | { key: 'loadedDay'; count: number; day: string }
    | { key: 'loadedNoRange'; count: number }
    | { key: 'nothingNew' };

/** The message for a load that worked; the dates stay ISO, for the caller to format. */
export function priceHistoryMessage(result: PriceHistoryLoad): PriceHistoryMessage {
    const { loaded: count, from, to } = result;
    if (count <= 0) return { key: 'nothingNew' };
    if (!from || !to) return { key: 'loadedNoRange', count };
    if (from === to) return { key: 'loadedDay', count, day: from };
    return { key: 'loaded', count, from, to };
}

/** The failures with a message of their own (justETF down, no history source); null for the usual error handling. */
export function priceHistoryErrorKey(err: unknown): 'unreachable' | 'noSource' | null {
    if (!(err instanceof ApiError)) return null;
    if (err.status === 503) return 'unreachable';
    if (err.status === 409) return 'noSource';
    return null;
}
