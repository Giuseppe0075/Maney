import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useAccounts, useCategories, useCategoryIndex, useCategoryUsage, useChanged, useTags } from '../../data/queries';
import type { Account, Category } from '../../types/ledger';
import type { BankImport, BankImportRow, RowStatus } from '../../types/bankImport';
import { canAccept, changeRow, reviewOf, skipPossibleDuplicates, switchKind, type RowChange } from '../../utils/bankReview';
import type { CategoryInfo } from '../../utils/categories';
import { toast } from '../../ui/toast';
import { useReviewSession, type ReviewSession } from './useReviewSession';

/** Everything the parts of a review share: the rows as edited so far, what they can point to, and the actions. */
export interface Review {
    session: ReviewSession;
    imp: BankImport;
    rows: BankImportRow[];
    readOnly: boolean;
    account: Account | undefined;
    accounts: Account[];
    /** Accounts a transfer of this import can go to: same currency, not this one, not archived. */
    transferAccounts: Account[];
    categories: Category[];
    index: Map<number, CategoryInfo>;
    usage: Record<number, number>;
    tags: string[];
    /** How many possible duplicates were set to "skip" when the page opened. */
    autoSkipped: number;
    /** Rows whose category was picked in this visit: where it came from no longer matters. */
    categoryTouched: ReadonlySet<number>;
    rememberOn: ReadonlySet<number>;
    /** False when the row can't be accepted yet (a transfer without its other account). */
    setStatus: (row: BankImportRow, status: RowStatus) => boolean;
    change: (row: BankImportRow, change: RowChange) => void;
    setCategory: (row: BankImportRow, categoryId: number | null) => void;
    setRemember: (row: BankImportRow, on: boolean) => void;
    /** Several rows at once, with a message that offers to take it back. */
    bulk: (items: ReturnType<typeof reviewOf>[], done: string) => void;
}

const withId = (set: ReadonlySet<number>, id: number, on: boolean) => {
    const next = new Set(set);
    if (on) next.add(id);
    else next.delete(id);
    return next;
};

export function useReview(initial: BankImport): Review {
    const { t } = useTranslation();
    const changed = useChanged();
    const { data: accounts = [] } = useAccounts();
    const { data: categories = [] } = useCategories();
    const { data: tags = [] } = useTags();
    const index = useCategoryIndex();
    const usage = useCategoryUsage();
    // Possible duplicates start as "skip" (docs/phase-5-bank-import.md): queued as edits, so they are saved and shown.
    const [autoSkipped] = useState(() => (initial.status === 'REVIEW' ? skipPossibleDuplicates(initial.rows) : []));
    const session = useReviewSession(initial, autoSkipped);
    const [categoryTouched, setCategoryTouched] = useState<ReadonlySet<number>>(() => new Set());
    const [rememberOn, setRememberOn] = useState<ReadonlySet<number>>(() => new Set());
    // Categories set aside when a row became a transfer, brought back if it goes back to an expense or income.
    const parked = useRef(new Map<number, number>());
    const imp = session.current;
    const account = accounts.find(a => a.id === imp.accountId);

    // A category or account that is gone: reload them so the pickers stop offering it.
    const gone = [...session.refused.values()].filter(r => r.code === 'GONE').length;
    const reload = useRef(changed);
    useEffect(() => {
        reload.current = changed;
    });
    useEffect(() => {
        if (gone > 0) void reload.current();
    }, [gone]);

    const setStatus = (row: BankImportRow, status: RowStatus) => {
        if (status === 'ACCEPTED' && !canAccept(row)) {
            toast({ message: t('bankImport.review.pickAccountFirst'), kind: 'note' });
            return false;
        }
        session.edit([changeRow(row, { status })]);
        return true;
    };

    return {
        session,
        imp,
        rows: session.rows,
        readOnly: imp.status !== 'REVIEW',
        account,
        accounts,
        transferAccounts: accounts.filter(a => !a.archived && a.id !== imp.accountId && (!account || a.currency === account.currency)),
        categories,
        index,
        usage,
        tags: tags.map(tag => tag.name),
        autoSkipped: autoSkipped.length,
        categoryTouched,
        rememberOn,
        setStatus,
        change: (row, rowChange) => {
            if (rowChange.kind === undefined) return session.edit([changeRow(row, rowChange, rememberOn.has(row.id))]);
            // "Remember" goes off for a row that can no longer be remembered.
            if (rowChange.kind === 'TRANSFER') setRememberOn(on => withId(on, row.id, false));
            session.edit([changeRow(row, { ...rowChange, ...switchKind(row, rowChange.kind, parked.current) })]);
        },
        setCategory: (row, categoryId) => {
            setCategoryTouched(touched => withId(touched, row.id, true));
            if (categoryId == null) setRememberOn(on => withId(on, row.id, false));
            session.edit([changeRow(row, { categoryId }, rememberOn.has(row.id) && categoryId != null)]);
        },
        setRemember: (row, on) => {
            setRememberOn(previous => withId(previous, row.id, on));
            session.edit([on ? changeRow(row, {}, true) : { ...changeRow(row, {}), remember: false }]);
        },
        bulk: (items, done) => {
            if (items.length === 0) {
                toast({ message: t('bankImport.bulk.nothing'), kind: 'note' });
                return;
            }
            const before = session.rows.filter(row => items.some(item => item.rowId === row.id)).map(reviewOf);
            session.edit(items);
            toast({ message: done, action: { label: t('common.undo'), onClick: () => session.latest().status === 'REVIEW' && session.edit(before) } });
        },
    };
}
