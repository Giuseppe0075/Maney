import { useMemo, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { IconChecks, IconCloudCheck, IconPlayerSkipForward, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { bankImportsApi } from '../../api/bankImports';
import { ApiError, errorCode } from '../../api/client';
import { PATHS } from '../../app/paths';
import { useChanged } from '../../data/queries';
import { useApiError } from '../../data/useApiError';
import { CommitSheet } from '../../features/import/CommitSheet';
import { Decide } from '../../features/import/Decide';
import { ROW_STATES, formatName, rowDomId } from '../../features/import/labels';
import { ReviewList } from '../../features/import/ReviewList';
import { FileIssues, Jev, Reconciliation, type JevState } from '../../features/import/ReviewNotes';
import { useReview } from '../../features/import/useReview';
import type { ReviewSession } from '../../features/import/useReviewSession';
import { Frame } from '../../features/manage/Frame';
import type { BankImport, BankImportRow } from '../../types/bankImport';
import { REVIEW_FILTERS, acceptReady, explainCommitError, filterCounts, matchesFilter, skipPossibleDuplicates, type ReviewFilter } from '../../utils/bankReview';
import { useFormat } from '../../utils/format';
import { isUnsure, jevEligible, mergeSuggestions } from '../../utils/jev';
import { Button, TextLink } from '../../ui/Button';
import { confirm } from '../../ui/confirm';
import { cx } from '../../ui/cx';
import { Menu } from '../../ui/Menu';
import { Sheet } from '../../ui/Sheet';
import { Empty, LoadError, LoadingRows, Note } from '../../ui/States';
import { toast } from '../../ui/toast';

const STEP = 80;
const NONE: ReadonlySet<number> = new Set();

/** The review of one bank import: what the bank says, row by row, before it becomes movements. */
export function ReviewPage() {
    const id = Number(useParams().id);
    const showError = useApiError();
    // The page edits its own copy, so it is read once and never refetched underneath the user.
    const { data, error, refetch } = useQuery({ queryKey: ['review', id], queryFn: () => bankImportsApi.get(id), staleTime: Infinity, gcTime: 0, enabled: query => query.state.data === undefined });
    if (data) return <Loaded key={data.id} initial={data} />;
    return <Frame place="import">{error ? <LoadError message={showError(error) ?? ''} onRetry={() => void refetch()} /> : <LoadingRows rows={8} />}</Frame>;
}

interface Problem {
    title: string;
    message: string;
}

function Loaded({ initial }: { initial: BankImport }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const navigate = useNavigate();
    const showError = useApiError();
    const changed = useChanged();
    const review = useReview(initial);
    const { session, imp, rows, readOnly, account } = review;

    const [filter, setFilter] = useState<ReviewFilter>(() => (initial.status === 'REVIEW' && initial.counts.pending > 0 ? 'pending' : 'all'));
    // Rows stay in the list they were shown in until the filter changes, so a row doesn't vanish while being decided.
    const [kept, setKept] = useState<ReadonlySet<number>>(() => new Set(initial.rows.filter(r => matchesFilter(r, filter, NONE)).map(r => r.id)));
    const [marked, setMarked] = useState<ReadonlySet<number>>(NONE);
    const [shown, setShown] = useState(STEP);
    const [walk, setWalk] = useState<{ order: number[]; startAt: number } | null>(null);
    const [problem, setProblem] = useState<Problem | null>(null);
    const [confirming, setConfirming] = useState(false);
    const [committing, setCommitting] = useState(false);
    const [jev, setJev] = useState<JevState>({ phase: 'idle' });

    const refusedIds = useMemo(() => new Set(session.refused.keys()), [session.refused]);
    const visible = useMemo(() => rows.filter(r => matchesFilter(r, filter, refusedIds) || kept.has(r.id) || marked.has(r.id)), [rows, filter, refusedIds, kept, marked]);
    const counts = useMemo(() => filterCounts(rows, refusedIds), [rows, refusedIds]);
    const states = ROW_STATES.map(state => ({ ...state, count: rows.filter(r => r.status === state.status).length }));
    const decided = rows.length - counts.pending;

    /** Shows a filter; the rows in it now (of `list`), and `keep`, stay listed until the filter changes again. */
    const choose = (next: ReviewFilter, keep: number[] = [], list: BankImportRow[] = rows) => {
        setFilter(next);
        setKept(new Set([...list.filter(r => matchesFilter(r, next, refusedIds)).map(r => r.id), ...keep]));
        setShown(STEP);
    };
    const walkPending = () => {
        const order = rows.filter(r => r.status === 'PENDING').map(r => r.id);
        if (order.length > 0) setWalk({ order, startAt: order[0] });
    };

    const askJev = async () => {
        setJev({ phase: 'asking' });
        try {
            const result = await bankImportsApi.suggestCategories(imp.id);
            // After a save that is running, so its older answer can't overwrite the suggestions.
            await session.settled();
            const merged = mergeSuggestions(session.latest(), result.bankImport, session.touchedIds());
            session.replace(merged);
            const { asked, suggested, failed, notAsked, problem: reason } = result;
            setJev({ phase: 'done', asked, suggested, failed, notAsked, problem: reason, unsure: merged.rows.filter(isUnsure).length });
        } catch (err) {
            const message = showError(err);
            setJev(message == null ? { phase: 'idle' } : { phase: 'error', message, busy: errorCode(err) === 'SUGGESTION_RUNNING' });
        }
    };

    /** Shows what a refused commit is about: the import is read again and the rows it names are brought forward. */
    const explainRefusal = async (err: ApiError, before: BankImportRow[]) => {
        const fresh = await bankImportsApi.get(imp.id);
        session.replace(fresh);
        const conflict = explainCommitError(err, before, fresh);
        const message = showError(err) ?? err.message;
        if (conflict.type === 'closed') return setProblem({ title: t('bankImport.commit.failed'), message });
        const ids = conflict.rowIds;
        const numbers = fresh.rows.filter(r => ids.includes(r.id)).map(r => r.rowNumber).join(', ');
        if (conflict.type === 'pending') {
            choose('pending', ids, fresh.rows);
            return setProblem({ title: t('bankImport.commit.pendingTitle'), message: t('bankImport.commit.pending', { count: fresh.counts.pending }) });
        }
        setMarked(new Set(ids));
        choose(conflict.type === 'transfers' ? 'duplicates' : 'all', ids, fresh.rows);
        setProblem(
            conflict.type === 'transfers'
                ? { title: t('bankImport.commit.transfersTitle'), message: t('bankImport.commit.transfers', { count: ids.length, rows: numbers }) }
                : { title: t('bankImport.commit.failed'), message: ids.length > 0 ? `${message} ${t('bankImport.commit.rowsList', { rows: numbers })}` : message },
        );
    };

    const commit = async () => {
        setCommitting(true);
        setProblem(null);
        try {
            if (!(await session.flush())) {
                const held = session.countRefused();
                if (held > 0) {
                    choose('errors');
                    setProblem({ title: t('bankImport.commit.heldTitle'), message: t('bankImport.commit.held', { count: held }) });
                }
                return;
            }
            const before = session.latest().rows;
            try {
                const done = await bankImportsApi.commit(imp.id);
                session.replace(done);
                setMarked(NONE);
                choose('all', [], done.rows);
                void changed();
                toast({ message: t('bankImport.commit.done', { count: done.counts.accepted }) });
            } catch (err) {
                // A 409 (rows to look at, import closed) or an invalid accepted row: both name the rows.
                if (err instanceof ApiError && (err.status === 409 || err.code === 'ROW_INVALID')) return await explainRefusal(err, before);
                throw err;
            }
        } catch (err) {
            const message = showError(err);
            if (message) setProblem({ title: t('bankImport.commit.failed'), message });
        } finally {
            setConfirming(false);
            setCommitting(false);
        }
    };

    const discard = async () => {
        if (!(await confirm({ title: t('bankImport.discard.title'), message: t('bankImport.discard.confirm', { file: imp.fileName ?? '' }), action: t('bankImport.discard.submit'), danger: true }))) return;
        try {
            await bankImportsApi.discard(imp.id);
            void changed();
            toast({ message: t('bankImport.discard.done') });
            navigate(PATHS.import, { viewTransition: true });
        } catch (err) {
            const message = showError(err);
            if (message) toast({ message, kind: 'error' });
        }
    };

    const acceptAll = () => {
        const items = acceptReady(rows);
        review.bulk(items, t('bankImport.bulk.accepted', { count: items.length }));
    };
    const skipDuplicates = () => {
        const items = skipPossibleDuplicates(rows);
        review.bulk(items, t('bankImport.bulk.skipped', { count: items.length }));
    };

    const leftOut = imp.rowsSkipped + imp.errors.length;
    return (
        <Frame
            place="import"
            title={imp.fileName ?? t('bankImport.history.noName')}
            note={
                <>
                    {t('bankImport.review.meta', { account: account?.name ?? `#${imp.accountId}`, format: imp.format === 'GENERIC' ? formatName(t, imp.mappingName, imp.preset) : t(`bankImport.presets.${imp.format}`), date: fmt.dateTime(imp.uploadedAt) })}
                    {leftOut > 0 && <span title={t('bankImport.summary.leftOutHint', { skipped: imp.rowsSkipped, errors: imp.errors.length })}> · {t('manage.import.notImported', { count: leftOut })}</span>}
                </>
            }
            action={
                readOnly ? (
                    <span className="stage-fill rounded-full px-4 py-2 text-sm font-semibold">{t(`bankImport.status.${imp.status}`)}</span>
                ) : (
                    <div className="flex items-center gap-2">
                        {counts.pending > 0 ? (
                            <Button variant="solid" size="lg" onClick={walkPending}>
                                {t('manage.import.start', { count: counts.pending })}
                            </Button>
                        ) : (
                            <Button variant="solid" size="lg" busy={committing} onClick={() => setConfirming(true)}>
                                {t('bankImport.commit.button')}
                            </Button>
                        )}
                        <Menu
                            className="stage-fill size-13!"
                            label={t('manage.import.more')}
                            actions={[
                                { label: t('bankImport.bulk.accept'), icon: <IconChecks size={17} />, onClick: acceptAll },
                                { label: t('bankImport.bulk.skipDuplicates'), icon: <IconPlayerSkipForward size={17} />, onClick: skipDuplicates },
                                { label: t('bankImport.commit.button'), icon: <IconCloudCheck size={17} />, onClick: () => setConfirming(true), hidden: counts.pending === 0 },
                                { label: t('bankImport.discard.button'), icon: <IconTrash size={17} />, danger: true, onClick: () => void discard() },
                            ]}
                        />
                    </div>
                )
            }
        >
            <div className="mb-8">
                <div className="mb-3 flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
                    <p className="font-semibold">{t('bankImport.quick.reviewed', { done: decided, total: rows.length })}</p>
                    {!readOnly && <SaveState session={session} />}
                </div>
                <span aria-hidden className="flex h-3 gap-0.5 overflow-hidden rounded-full bg-fill">
                    {states.map(({ status, color, count }) => count > 0 && <span key={status} className="transition-[flex-grow] duration-300" style={{ flexGrow: count, background: color }} />)}
                </span>
                <ul className="mt-3 flex flex-wrap gap-x-5 gap-y-1 text-sm">
                    {states.map(({ status, filter: name, color, count }) => (
                        <li key={status} className="flex items-center gap-2">
                            <span aria-hidden className="size-2.5 rounded-[3px]" style={{ background: color }} />
                            {t(`bankImport.filters.${name}`)} <b className="num font-semibold">{count}</b>
                        </li>
                    ))}
                </ul>
            </div>

            {session.saveError && (
                <div className="mb-6">
                    <LoadError message={session.saveError} onRetry={() => void session.flush()} />
                </div>
            )}
            {problem && (
                <Note kind="error" title={problem.title} className="mb-6">
                    {problem.message}
                </Note>
            )}
            {imp.status === 'COMMITTED' && (
                <Note className="mb-6" title={t('bankImport.commit.committedTitle')}>
                    {t('bankImport.commit.committed', { count: imp.counts.accepted, date: fmt.dateTime(imp.committedAt) })} <TextLink to={`${PATHS.flows}?account=${imp.accountId}#movements`}>{t('shell.rooms.flows')}</TextLink>
                </Note>
            )}
            <Reconciliation review={review} />
            {review.autoSkipped > 0 && !readOnly && counts.possibleDuplicates > 0 && (
                <Note
                    kind="warn"
                    className="mb-6"
                    action={
                        <Button size="sm" onClick={() => choose('possibleDuplicates')}>
                            {t('bankImport.review.showThem')}
                        </Button>
                    }
                >
                    {t('bankImport.review.autoSkipped', { count: review.autoSkipped })}
                </Note>
            )}
            {!readOnly && imp.assistantAvailable && <Jev state={jev} eligible={rows.filter(jevEligible).length} onAsk={() => void askJev()} />}
            <FileIssues errors={imp.errors} warnings={imp.warnings} />

            {imp.status !== 'DISCARDED' && (
                <>
                    <div role="group" aria-label={t('bankImport.filters.label')} className="-mx-4.5 flex gap-1.5 overflow-x-auto px-4.5 pb-1 [scrollbar-width:none] md:mx-0 md:flex-wrap md:px-0">
                        {REVIEW_FILTERS.filter(f => counts[f] > 0 || f === filter).map(f => (
                            <button key={f} type="button" aria-pressed={f === filter} onClick={() => choose(f)} className={cx('h-9 shrink-0 rounded-full px-3.5 text-sm font-semibold transition-colors', f === filter ? 'bg-ink text-bg' : 'bg-fill hover:bg-fill-2')}>
                                {t(`bankImport.filters.${f}`)} <span className="num opacity-75">{counts[f]}</span>
                            </button>
                        ))}
                    </div>
                    {visible.length === 0 ? (
                        <div className="mt-6">
                            <Empty title={t(filter === 'pending' && rows.length > 0 ? 'bankImport.review.allReviewed' : 'bankImport.review.noRows')} />
                        </div>
                    ) : (
                        <ReviewList rows={visible.slice(0, shown)} marked={marked} review={review} onOpen={id => setWalk({ order: visible.map(r => r.id), startAt: id })} />
                    )}
                    {visible.length > shown && (
                        <Button className="mt-5 w-full" onClick={() => setShown(shown + STEP)}>
                            {t('manage.import.showMore', { count: Math.min(STEP, visible.length - shown) })}
                        </Button>
                    )}
                    {!readOnly && <p className="mt-6 text-[0.8125rem] text-ink-2 max-md:hidden">{t('manage.import.keys')}</p>}
                </>
            )}

            <Sheet
                focusPanel
                open={walk !== null}
                onClose={() => {
                    setWalk(null);
                    if (walk) document.getElementById(rowDomId(walk.startAt))?.focus({ preventScroll: true });
                }}
                title={t(readOnly ? 'bankImport.review.tableLabel' : 'bankImport.quick.title')}
            >
                {walk && (
                    <Decide
                        review={review}
                        {...walk}
                        onClose={() => setWalk(null)}
                        onConfirm={() => {
                            setWalk(null);
                            setConfirming(true);
                        }}
                    />
                )}
            </Sheet>
            <Sheet open={confirming} onClose={() => !committing && setConfirming(false)} title={t('bankImport.commit.title')}>
                <CommitSheet
                    rows={rows}
                    busy={committing}
                    onConfirm={() => void commit()}
                    onShowPending={() => {
                        setConfirming(false);
                        choose('pending');
                    }}
                />
            </Sheet>
        </Frame>
    );
}

function SaveState({ session }: { session: ReviewSession }) {
    const { t } = useTranslation();
    return (
        <p role="status" className={cx('text-sm', session.saveError ? 'font-semibold text-down' : 'text-ink-2')}>
            {session.saveError
                ? t('bankImport.save.error', { count: session.unsaved })
                : session.saving
                  ? t('bankImport.save.saving')
                  : session.unsaved > 0
                    ? t('bankImport.save.waiting', { count: session.unsaved })
                    : t('bankImport.save.saved')}
        </p>
    );
}
