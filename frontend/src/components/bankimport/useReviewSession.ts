import { useEffect, useMemo, useState, useSyncExternalStore } from 'react';
import { bankImportsApi } from '../../api/bankImports';
import { useApiError } from '../../hooks/useApiError';
import type { BankImport, BankImportRow, RowReview } from '../../types/bankImport';
import { withEdits } from '../../utils/bankReview';
import { ReviewSaver, type RowRefusal } from '../../utils/reviewSaver';

export interface ReviewSession {
    /** The import as the server last returned it. */
    current: BankImport;
    /** The import as the server last returned it, read at call time (for async handlers). */
    latest: () => BankImport;
    /** Its rows with the local edits (waiting, being saved, or refused) laid over them. */
    rows: BankImportRow[];
    /** Queues review items; they are saved in batches shortly after the last change. */
    edit: (items: RowReview[]) => void;
    /** Drops a row's local edit (e.g. a refused one): the row shows the saved state again. */
    revert: (rowId: number) => void;
    /** Edits waiting to be saved or being saved. */
    unsaved: number;
    saving: boolean;
    /** Why the last save failed (the edits are kept and retried with the next change or `flush`). */
    saveError: string | null;
    /** Rows whose edit the server refused, with why; the row keeps showing the edit until it is changed or reverted. */
    refused: ReadonlyMap<number, RowRefusal>;
    /** How many rows are refused right now, read at call time (for async handlers). */
    countRefused: () => number;
    /** Rows whose "remember" was saved in this visit. */
    remembered: ReadonlySet<number>;
    /** Rows edited in this visit (saved or not), read at call time. */
    touchedIds: () => ReadonlySet<number>;
    /** Resolves when no save is running, so the next `latest()` is not overwritten by an older answer. */
    settled: () => Promise<void>;
    /** Saves everything now; true when nothing is left unsaved or refused. */
    flush: () => Promise<boolean>;
    /** Takes a fresh copy of the import from the server (after a commit, a conflict, a reload). */
    replace: (fresh: BankImport) => void;
}

/** The review state of an import, saved with `PATCH /rows` by a {@link ReviewSaver}. */
export function useReviewSession(initial: BankImport, initialEdits: RowReview[] = []): ReviewSession {
    // useApiError's handler keeps its identity, so the saver can hold on to it.
    const describe = useApiError();
    const [saver] = useState(
        () => new ReviewSaver(initial, { send: bankImportsApi.review, get: bankImportsApi.get, describe }, initialEdits),
    );
    const state = useSyncExternalStore(saver.subscribe, saver.getState);

    // Autosave while the page is open; leaving sends what is still waiting (after a save that is running, if any).
    useEffect(() => {
        saver.attach();
        return saver.detach;
    }, [saver]);

    // Leaving the page with unsaved or refused edits: the browser asks first.
    const unsaved = state.queued.size + state.inFlight.size;
    const atRisk = unsaved + state.held.size;
    useEffect(() => {
        if (atRisk === 0) return;
        const warn = (event: BeforeUnloadEvent) => event.preventDefault();
        window.addEventListener('beforeunload', warn);
        return () => window.removeEventListener('beforeunload', warn);
    }, [atRisk]);

    const { current, inFlight, held, queued } = state;
    const overlay = useMemo(() => new Map([...inFlight, ...held, ...queued]), [inFlight, held, queued]);
    const rows = useMemo(() => withEdits(current.rows, overlay), [current.rows, overlay]);

    return {
        current,
        latest: saver.latest,
        rows,
        edit: saver.edit,
        revert: saver.revert,
        unsaved,
        saving: state.saving,
        saveError: state.error,
        refused: state.refused,
        countRefused: saver.countRefused,
        remembered: state.remembered,
        touchedIds: saver.touchedIds,
        settled: saver.settled,
        flush: saver.flush,
        replace: saver.replace,
    };
}
