/**
 * Saving the review of a bank import, without React: local edits are queued, sent with `PATCH /rows` in debounced
 * batches, and the server's refusals are kept on their rows. `useReviewSession` wraps it for the page.
 */
import { ApiError, errorCode } from '../api/client';
import type { BankImport, BankImportRow, RowReview } from '../types/bankImport';
import type { ErrorCode } from '../types/errors';
import { batchReviews, cleanReview, mergeBack, problemRowNumbers, rowProblem } from './bankReview';

/** Edits are saved this long after the last change. */
export const AUTOSAVE_DELAY_MS = 800;

export interface SaverState {
    /** The import as the server last returned it. */
    current: BankImport;
    /** Edits waiting for the next save. */
    queued: ReadonlyMap<number, RowReview>;
    /** Edits being sent now. */
    inFlight: ReadonlyMap<number, RowReview>;
    /** Edits the server refused: still shown on their rows, not sent again until the row is changed or reverted. */
    held: ReadonlyMap<number, RowReview>;
    /** Why each held edit was refused. */
    refused: ReadonlyMap<number, RowRefusal>;
    /** Rows whose "remember" was saved in this visit. */
    remembered: ReadonlySet<number>;
    saving: boolean;
    /** Why the last save failed; the edits stay queued and go again with the next change or `flush`. */
    error: string | null;
}

export interface SaverDeps {
    send: (importId: number, batch: RowReview[]) => Promise<BankImport>;
    get: (importId: number) => Promise<BankImport>;
    /** The message to show for a failed call (it also handles a 401). */
    describe: (err: unknown) => string | null;
    delayMs?: number;
}

/**
 * Why the server refused a row's edit: an error code to translate (`GONE`: the row, its category or its other account
 * no longer exists), else the English detail.
 */
export interface RowRefusal {
    code: ErrorCode | 'GONE' | null;
    detail: string;
}

/** The refusal of a "Row N" problem: its code, and the detail without the "Row N:" prefix. */
const refusalOf = (err: ApiError): RowRefusal => ({
    code: errorCode(err),
    detail: rowProblem(err.message)?.reason ?? err.message,
});

/** How one round of saving ended: all sent, refused rows set aside (send the rest now), or stopped by an error. */
type SaveOutcome = 'done' | 'retry' | 'failed';

export type SaveFailure =
    | { kind: 'rows'; refused: Map<number, RowRefusal> }
    | { kind: 'closed' }
    | { kind: 'failed' };

/**
 * What a failed batch means:
 * - `rows`: the server refused some of its items (a problem with `rowNumber`, field errors on `rows[i]…`, or a 404 for a row,
 *   category or account that is gone). For a 404 without a row id, the items that set a category or account other
 *   than the saved one are the suspects (all of them if none does).
 * - `closed`: the import is no longer in review (409).
 * - `failed`: anything else (network, server error); worth retrying as it is.
 */
export function classifyFailure(err: unknown, batch: RowReview[], rows: BankImportRow[]): SaveFailure {
    if (!(err instanceof ApiError)) return { kind: 'failed' };
    if (err.status === 409) return { kind: 'closed' };
    const inBatch = new Set(batch.map(i => i.rowId));
    const refused = new Map<number, RowRefusal>();
    if (err.status === 400) {
        const numbers = new Set(problemRowNumbers(err));
        for (const row of rows) if (numbers.has(row.rowNumber) && inBatch.has(row.id)) refused.set(row.id, refusalOf(err));
        for (const [field, message] of Object.entries(err.fieldErrors)) {
            const match = /^rows\[(\d+)\]\.?(.*)$/.exec(field);
            const item = match ? batch[Number(match[1])] : undefined;
            if (item && !refused.has(item.rowId)) {
                refused.set(item.rowId, { code: null, detail: match?.[2] ? `${match[2]}: ${message}` : message });
            }
        }
    } else if (err.status === 404) {
        const gone: RowRefusal = { code: 'GONE', detail: err.message };
        const rowId = /Row not found: (\d+)/.exec(err.message);
        if (rowId && inBatch.has(Number(rowId[1]))) {
            refused.set(Number(rowId[1]), gone);
        } else {
            const saved = new Map(rows.map(r => [r.id, r]));
            const suspects = batch.filter(item => {
                const row = saved.get(item.rowId);
                const newCategory = item.categoryId != null && item.categoryId !== row?.categoryId;
                const newAccount =
                    item.kind === 'TRANSFER' && item.transferAccountId != null && item.transferAccountId !== row?.transferAccountId;
                return !row || newCategory || newAccount;
            });
            for (const item of suspects.length > 0 ? suspects : batch) refused.set(item.rowId, gone);
        }
    }
    return refused.size > 0 ? { kind: 'rows', refused } : { kind: 'failed' };
}

/**
 * Queue, debounce and save loop of a review. Methods are bound (safe to pass around); `subscribe`/`getState` fit
 * React's `useSyncExternalStore`. It starts detached: `attach` turns autosave on, `detach` turns it off and still sends
 * what is left (also after a save that is running).
 */
export class ReviewSaver {
    private state: SaverState;
    private readonly listeners = new Set<() => void>();
    private readonly deps: SaverDeps;
    private timer: ReturnType<typeof setTimeout> | null = null;
    private running: Promise<SaveOutcome> | null = null;
    private attached = false;
    /** The import left review (committed or discarded): nothing more can be saved. */
    private closed = false;
    /** Every row edited in this visit (saved or not), so a later server answer doesn't overwrite the user's choice. */
    private readonly touched = new Set<number>();

    constructor(initial: BankImport, deps: SaverDeps, initialEdits: RowReview[] = []) {
        this.deps = deps;
        this.closed = initial.status !== 'REVIEW';
        this.state = {
            current: initial,
            queued: new Map(),
            inFlight: new Map(),
            held: new Map(),
            refused: new Map(),
            remembered: new Set(),
            saving: false,
            error: null,
        };
        if (initialEdits.length > 0 && !this.closed) {
            this.state = { ...this.state, queued: this.queue(initialEdits) };
            for (const item of initialEdits) this.touched.add(item.rowId);
        }
    }

    subscribe = (listener: () => void) => {
        this.listeners.add(listener);
        return () => {
            this.listeners.delete(listener);
        };
    };

    getState = () => this.state;

    latest = () => this.state.current;

    countRefused = () => this.state.refused.size;

    /** Rows edited in this visit, saved or not (a copy). */
    touchedIds = (): ReadonlySet<number> => new Set(this.touched);

    /** Resolves when no save is running (one that starts afterwards is not waited for). */
    settled = async (): Promise<void> => {
        while (this.running) await this.running.catch(() => undefined);
    };

    attach = () => {
        this.attached = true;
        this.schedule();
    };

    detach = () => {
        this.attached = false;
        this.clearTimer();
        if (this.state.queued.size > 0) void this.flush();
    };

    /** Queues review items (a newer edit of a row replaces the older one); a new edit after a failure is a retry. */
    edit = (items: RowReview[]) => {
        if (items.length === 0 || this.closed) return;
        for (const item of items) this.touched.add(item.rowId);
        const held = new Map(this.state.held);
        const refused = new Map(this.state.refused);
        for (const item of items) {
            held.delete(item.rowId);
            refused.delete(item.rowId);
        }
        this.set({ queued: this.queue(items), held, refused, error: null });
        this.schedule();
    };

    /** Drops the local edit of a row (queued or refused): it shows the saved state again. */
    revert = (rowId: number) => {
        const queued = new Map(this.state.queued);
        const held = new Map(this.state.held);
        const refused = new Map(this.state.refused);
        queued.delete(rowId);
        held.delete(rowId);
        refused.delete(rowId);
        this.set({ queued, held, refused });
    };

    /** Takes a fresh copy of the import (after a commit, a conflict, a reload). */
    replace = (fresh: BankImport) => {
        if (fresh.status !== 'REVIEW') {
            this.closed = true;
            this.clearTimer();
            this.set({ current: fresh, queued: new Map(), held: new Map(), refused: new Map() });
        } else {
            this.set({ current: fresh });
        }
    };

    /** Saves everything now; true when nothing is left unsaved (no queued and no refused edits). */
    flush = (): Promise<boolean> => this.drain(true);

    /**
     * Sends the queue. A refusal sets its rows aside and sends the rest at once; after a save that went through, `all`
     * goes on with the edits made meanwhile, otherwise they wait for the debounce (re-armed by the save).
     */
    private async drain(all: boolean): Promise<boolean> {
        this.clearTimer();
        for (;;) {
            while (this.running) await this.running;
            if (this.state.queued.size === 0) return this.state.held.size === 0 && !this.closed;
            const run = this.runSave();
            this.running = run;
            let outcome: SaveOutcome;
            try {
                outcome = await run;
            } finally {
                this.running = null;
            }
            if (outcome === 'failed') return false;
            if (outcome === 'done' && !all) return true;
        }
    }

    private set(patch: Partial<SaverState>) {
        this.state = { ...this.state, ...patch };
        for (const listener of this.listeners) listener();
    }

    private clearTimer() {
        if (this.timer != null) clearTimeout(this.timer);
        this.timer = null;
    }

    private schedule() {
        this.clearTimer();
        if (!this.attached || this.closed || this.state.error != null || this.state.queued.size === 0) return;
        this.timer = setTimeout(() => {
            this.timer = null;
            void this.drain(false);
        }, this.deps.delayMs ?? AUTOSAVE_DELAY_MS);
    }

    /** The item as the server will take it, for this row. */
    private clean(item: RowReview): RowReview {
        const row = this.state.current.rows.find(r => r.id === item.rowId);
        return cleanReview(item, row?.merchant ?? '', this.state.remembered.has(item.rowId));
    }

    /** The queue with `items` added; an item without an explicit `remember` keeps the one of the edit it replaces. */
    private queue(items: RowReview[]): Map<number, RowReview> {
        const queued = new Map(this.state.queued);
        for (const item of items) {
            const older = queued.get(item.rowId) ?? this.state.held.get(item.rowId);
            const carried = item.remember === undefined && older?.remember ? { ...item, remember: true } : item;
            queued.set(item.rowId, this.clean(carried));
        }
        return queued;
    }

    /** Failed items back under the edits made since; cleaned again (a newer edit may have made "remember" moot). */
    private putBack(items: RowReview[]): Map<number, RowReview> {
        const merged = mergeBack(new Map(items.map(i => [i.rowId, i])), this.state.queued);
        return new Map([...merged].map(([id, item]) => [id, this.clean(item)]));
    }

    /** Sends the queue once. */
    private async runSave(): Promise<SaveOutcome> {
        let remaining = [...this.state.queued.values()];
        this.set({ queued: new Map(), inFlight: new Map(remaining.map(i => [i.rowId, i])), saving: true });
        try {
            for (const batch of batchReviews(remaining)) {
                let fresh: BankImport;
                try {
                    fresh = await this.deps.send(this.state.current.id, batch);
                } catch (err) {
                    return await this.failed(err, batch, remaining);
                }
                const done = new Set(batch.map(i => i.rowId));
                remaining = remaining.filter(i => !done.has(i.rowId));
                const rememberedNow = batch.filter(i => i.remember).map(i => i.rowId);
                this.set({
                    current: fresh,
                    inFlight: new Map(remaining.map(i => [i.rowId, i])),
                    remembered: rememberedNow.length > 0 ? new Set([...this.state.remembered, ...rememberedNow]) : this.state.remembered,
                    error: null,
                });
            }
            return 'done';
        } finally {
            this.set({ inFlight: new Map(), saving: false });
            this.schedule();
        }
    }

    private async failed(err: unknown, batch: RowReview[], remaining: RowReview[]): Promise<SaveOutcome> {
        const id = this.state.current.id;
        if (err instanceof ApiError && (err.status === 404 || err.status === 409)) {
            // Fresh rows tell a missing category from a missing import, and show what a closed import ended up as.
            try {
                this.replaceQuietly(await this.deps.get(id));
            } catch {
                return this.close(this.deps.describe(err));
            }
        }
        const failure = classifyFailure(err, batch, this.state.current.rows);
        if (failure.kind === 'closed' || this.closed) return this.close(this.deps.describe(err));
        if (failure.kind === 'rows') {
            const held = new Map(this.state.held);
            const refused = new Map(this.state.refused);
            for (const item of batch) {
                const reason = failure.refused.get(item.rowId);
                if (reason === undefined) continue;
                held.set(item.rowId, item);
                refused.set(item.rowId, reason);
            }
            const rest = remaining.filter(i => !failure.refused.has(i.rowId));
            this.set({ held, refused, queued: this.putBack(rest) });
            return 'retry';
        }
        const message = this.deps.describe(err) ?? (err instanceof Error ? err.message : String(err));
        this.set({ error: message, queued: this.putBack(remaining) });
        return 'failed';
    }

    private replaceQuietly(fresh: BankImport) {
        if (fresh.status !== 'REVIEW') this.closed = true;
        this.set({ current: fresh });
    }

    /** The import can't take edits any more: they are dropped (nothing left to warn about) and the reason is shown. */
    private close(message: string | null): 'failed' {
        this.closed = true;
        this.clearTimer();
        this.set({ queued: new Map(), held: new Map(), refused: new Map(), error: message });
        return 'failed';
    }
}
