import { useSearchParams } from 'react-router-dom';
import { TRANSACTION_KINDS, type TransactionKind } from '../../types/ledger';
import { monthOf, today } from '../../utils/format';
import { isPeriod, isYear, type Period } from '../../utils/flows';

export interface FlowState {
    period: Period;
    category: number | null;
    account: number | null;
    kind: TransactionKind | null;
    tag: string | null;
    /** One day of the period, picked in the calendar. */
    day: string | null;
    q: string;
}

const id = (text: string | null) => (text && /^\d+$/.test(text) ? Number(text) : null);

/** What the page shows is in its address, so a view can be linked, reloaded and gone back to. */
export function useFlowState(): [FlowState, (change: Partial<FlowState>) => void] {
    const [params, setParams] = useSearchParams();
    const p = params.get('p');
    const period = isPeriod(p) ? p : today().slice(0, 4);
    const day = params.get('day');
    const kind = params.get('kind') as TransactionKind | null;
    const state: FlowState = {
        period,
        category: id(params.get('category')),
        account: id(params.get('account')),
        kind: kind && TRANSACTION_KINDS.includes(kind) ? kind : null,
        tag: params.get('tag') || null,
        day: day && day.startsWith(period) ? day : null,
        q: params.get('q') ?? '',
    };
    const update = (change: Partial<FlowState>) => {
        const next = { ...state, ...change };
        // A day belongs to the period it was picked in.
        if (change.period !== undefined && change.day === undefined) next.day = null;
        const search = new URLSearchParams();
        const now = monthOf(today());
        if (!(isYear(next.period) && next.period === now.slice(0, 4))) search.set('p', next.period);
        if (next.category != null) search.set('category', String(next.category));
        if (next.account != null) search.set('account', String(next.account));
        if (next.kind) search.set('kind', next.kind);
        if (next.tag) search.set('tag', next.tag);
        if (next.day) search.set('day', next.day);
        if (next.q) search.set('q', next.q);
        setParams(search, { replace: true, preventScrollReset: true });
    };
    return [state, update];
}
