import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { bankImportsApi } from '../../api/bankImports';
import { ApiError } from '../../api/client';
import { useApiError } from '../../hooks/useApiError';
import type { BankImport, BankImportRow, RowReview } from '../../types/bankImport';
import { batchReviews, mergeBack, rowProblem, withEdits } from '../../utils/bankReview';

/** Edits are saved this long after the last change. */
const AUTOSAVE_DELAY_MS = 800;

export interface ReviewSession {
    /** The import as the server last returned it. */
    current: BankImport;
    /** The import as the server last returned it, read at call time (for async handlers). */
    latest: () => BankImport;
    /** Its rows with the edits not saved yet laid over them. */
    rows: BankImportRow[];
    /** Queues review items; they are saved in batches shortly after the last change. */
    edit: (items: RowReview[]) => void;
    /** Edits waiting to be saved or being saved. */
    unsaved: number;
    saving: boolean;
    /** Why the last save failed (the edits are kept and retried with the next change or `flush`). */
    saveError: string | null;
    /** Rows whose edit the server refused, with its reason; the row shows the saved state again. */
    refused: ReadonlyMap<number, string>;
    /** Rows whose "remember" was saved in this visit. */
    remembered: ReadonlySet<number>;
    /** Saves everything now; true when nothing is left unsaved. */
    flush: () => Promise<boolean>;
    /** Takes a fresh copy of the import from the server (after a commit, a conflict, a reload). */
    replace: (fresh: BankImport) => void;
}

/**
 * Local review state over an import in review: edits show at once and are saved with `PATCH /rows` in debounced
 * batches (at most 200 "remember" items each). A refused item ("Row 5: …") is dropped and reported on its row, and the
 * rest is saved again; any other failure keeps the edits and shows the error.
 */
export function useReviewSession(initial: BankImport, initialEdits: RowReview[] = []): ReviewSession {
    const onApiError = useApiError();
    const [current, setCurrent] = useState(initial);
    const [edits, setEditsState] = useState<Map<number, RowReview>>(() => new Map(initialEdits.map(i => [i.rowId, i])));
    const [inFlight, setInFlightState] = useState<Map<number, RowReview>>(() => new Map());
    const [saving, setSaving] = useState(false);
    const [saveError, setSaveError] = useState<string | null>(null);
    const [refused, setRefused] = useState<Map<number, string>>(() => new Map());
    const [remembered, setRemembered] = useState<Set<number>>(() => new Set());

    // Mirrors for the async save loop, which must see the latest values.
    const editsRef = useRef(edits);
    const currentRef = useRef(current);
    const flushing = useRef<Promise<boolean> | null>(null);
    const setEdits = useCallback((next: Map<number, RowReview>) => {
        editsRef.current = next;
        setEditsState(next);
    }, []);

    const edit = useCallback((items: RowReview[]) => {
        if (items.length === 0) return;
        const next = new Map(editsRef.current);
        for (const item of items) {
            const older = next.get(item.rowId);
            next.set(item.rowId, older?.remember && item.remember === undefined ? { ...item, remember: true } : item);
        }
        setEdits(next);
        setRefused(previous => {
            if (!items.some(i => previous.has(i.rowId))) return previous;
            const copy = new Map(previous);
            for (const i of items) copy.delete(i.rowId);
            return copy;
        });
    }, [setEdits]);

    const replace = useCallback((fresh: BankImport) => {
        currentRef.current = fresh;
        setCurrent(fresh);
    }, []);

    /** Sends the queued edits once; true when they were all saved (edits made meanwhile may be waiting). */
    const runSave = useCallback(async (): Promise<boolean> => {
        let remaining = [...editsRef.current.values()];
        const sent = new Map(editsRef.current);
        setEdits(new Map());
        setInFlightState(sent);
        setSaving(true);
        try {
            for (const batch of batchReviews(remaining)) {
                const fresh = await bankImportsApi.review(currentRef.current.id, batch);
                currentRef.current = fresh;
                setCurrent(fresh);
                const done = new Set(batch.map(i => i.rowId));
                remaining = remaining.filter(i => !done.has(i.rowId));
                const rememberedNow = batch.filter(i => i.remember).map(i => i.rowId);
                if (rememberedNow.length > 0) setRemembered(previous => new Set([...previous, ...rememberedNow]));
            }
            setSaveError(null);
            return true;
        } catch (err) {
            const back = new Map(remaining.map(i => [i.rowId, i]));
            const problem = err instanceof ApiError && err.status === 400 ? rowProblem(err.message) : null;
            const refusedRow = problem
                ? currentRef.current.rows.find(r => r.rowNumber === problem.rowNumber && back.has(r.id))
                : undefined;
            if (problem && refusedRow) {
                // Drop the refused item; the others go again with the next save.
                back.delete(refusedRow.id);
                setRefused(previous => new Map(previous).set(refusedRow.id, problem.reason));
                setSaveError(null);
            } else {
                const message = onApiError(err);
                setSaveError(message);
                if (err instanceof ApiError && err.status === 409) {
                    // No longer in review (committed or discarded elsewhere): show what the server has.
                    try {
                        replace(await bankImportsApi.get(currentRef.current.id));
                    } catch {
                        // The error above is already shown.
                    }
                    return false;
                }
            }
            setEdits(mergeBack(back, editsRef.current));
            return false;
        } finally {
            setInFlightState(new Map());
            setSaving(false);
        }
    }, [onApiError, replace, setEdits]);

    const flush = useCallback(async (): Promise<boolean> => {
        for (;;) {
            while (flushing.current) await flushing.current;
            if (editsRef.current.size === 0) return true;
            const run = runSave().finally(() => {
                flushing.current = null;
            });
            flushing.current = run;
            if (!(await run)) return false;
        }
    }, [runSave]);

    // Autosave: shortly after the last edit. After a failure it waits for the next edit (or a manual retry).
    useEffect(() => {
        if (edits.size === 0 || saving || saveError) return;
        const timer = window.setTimeout(() => void flush(), AUTOSAVE_DELAY_MS);
        return () => window.clearTimeout(timer);
    }, [edits, saving, saveError, flush]);

    // A refused item leaves the others waiting: save them at once.
    useEffect(() => {
        if (refused.size > 0 && edits.size > 0 && !saving && !saveError) void flush();
    }, [refused, edits, saving, saveError, flush]);

    // A new edit after a failure is a retry.
    const editAndRetry = useCallback(
        (items: RowReview[]) => {
            setSaveError(null);
            edit(items);
        },
        [edit],
    );

    // Leaving for another page of the app: what is still waiting is sent anyway (nobody is left to show an error).
    useEffect(
        () => () => {
            const items = [...editsRef.current.values()];
            if (items.length === 0) return;
            const id = currentRef.current.id;
            void batchReviews(items).reduce<Promise<unknown>>(
                (previous, batch) => previous.then(() => bankImportsApi.review(id, batch)),
                Promise.resolve(),
            ).catch(() => undefined);
        },
        [],
    );

    // Leaving the page with unsaved edits: the browser asks first.
    const unsaved = edits.size + inFlight.size;
    useEffect(() => {
        if (unsaved === 0) return;
        const warn = (event: BeforeUnloadEvent) => event.preventDefault();
        window.addEventListener('beforeunload', warn);
        return () => window.removeEventListener('beforeunload', warn);
    }, [unsaved]);

    const overlay = useMemo(() => (inFlight.size === 0 ? edits : new Map([...inFlight, ...edits])), [inFlight, edits]);
    const rows = useMemo(() => withEdits(current.rows, overlay), [current.rows, overlay]);
    const latest = useCallback(() => currentRef.current, []);

    return {
        current,
        latest,
        rows,
        edit: editAndRetry,
        unsaved,
        saving,
        saveError,
        refused,
        remembered,
        flush,
        replace,
    };
}
