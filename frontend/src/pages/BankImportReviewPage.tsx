import { useCallback, useEffect, useEffectEvent, useMemo, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import {
    Accordion,
    Alert,
    Anchor,
    Badge,
    Button,
    Card,
    Chip,
    CloseButton,
    Group,
    List,
    Loader,
    Modal,
    Pagination,
    ScrollArea,
    SimpleGrid,
    Stack,
    Text,
    Title,
    Tooltip,
} from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import {
    IconAlertTriangle,
    IconArrowLeft,
    IconCheck,
    IconChecks,
    IconCloudCheck,
    IconCloudUpload,
    IconKeyboard,
    IconListCheck,
    IconPlayerSkipForward,
    IconScale,
    IconSparkles,
    IconTrash,
} from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { bankImportsApi } from '../api/bankImports';
import { ApiError, errorCode } from '../api/client';
import { categoriesApi } from '../api/categories';
import { QuickReview } from '../components/bankimport/QuickReview';
import { ReviewCards, ReviewTable, type RowActions, type RowsContext } from '../components/bankimport/ReviewRows';
import { IMPORT_STATUS_COLOR, formatName, rowDomId } from '../components/bankimport/labels';
import { useReviewSession } from '../components/bankimport/useReviewSession';
import { NUMERIC_CELL } from '../components/charts/style';
import { PATHS } from '../components/layout/nav';
import { ErrorAlert, LoadingState } from '../components/states';
import { useData } from '../context/data';
import { useApiError } from '../hooks/useApiError';
import { useLoad } from '../hooks/useLoad';
import type { BankImport, BankImportRow, RowStatus, SuggestResponse } from '../types/bankImport';
import {
    REVIEW_FILTERS,
    acceptReady,
    canAccept,
    canRemember,
    changeRow,
    explainCommitError,
    filterCounts,
    isUncategorized,
    matchesFilter,
    skipPossibleDuplicates,
    switchKind,
    type ReviewFilter,
    type RowChange,
} from '../utils/bankReview';
import { indexCategories, rollUpUsage } from '../utils/categories';
import { gainColor, useFormat } from '../utils/format';
import { isUnsure, jevEligible, markAsked, mayAutoOpenQuickReview, mergeSuggestions, readAsked, shouldAutoSuggest } from '../utils/jev';
import { CountUp } from '../components/CountUp';

/** Rows per page of the review list. */
const PAGE_SIZE = 50;

/** The review of one bank import (`/bank-import/:id`). */
export function BankImportReviewPage() {
    const { id } = useParams();
    const { t } = useTranslation();
    const load = useCallback(() => bankImportsApi.get(Number(id)), [id]);
    const { data, error, reload } = useLoad(load);
    if (error && !data) {
        return (
            <Stack>
                <BackLink />
                <ErrorAlert message={error} onRetry={reload} />
            </Stack>
        );
    }
    if (!data || data.id !== Number(id)) return <LoadingState label={t('bankImport.review.loading')} />;
    return <Review key={data.id} initial={data} />;
}

function BackLink() {
    const { t } = useTranslation();
    return (
        <Anchor component={Link} to={PATHS.bankImport} size="sm">
            <Group gap={4}>
                <IconArrowLeft size={14} />
                {t('bankImport.review.back')}
            </Group>
        </Anchor>
    );
}

/** Jev's suggestions on this page: not asked, asking, the last answer, or why the call failed. */
type JevState =
    | { phase: 'idle'; asked: boolean }
    | { phase: 'asking' }
    | ({ phase: 'done'; unsure: number } & Omit<SuggestResponse, 'bankImport'>)
    /** `busy`: another call is already running for this import (SUGGESTION_RUNNING), not a failure. */
    | { phase: 'error'; message: string; busy: boolean };

type CommitProblem =
    | { type: 'pending'; count: number }
    | { type: 'transfers'; rows: number[] }
    | { type: 'held'; count: number }
    | { type: 'other'; message: string; rows: number[] };

function Review({ initial }: { initial: BankImport }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const navigate = useNavigate();
    const onApiError = useApiError();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const { accounts, categories, tags, changed } = useData();

    // Possible duplicates start as "skip" (docs/phase-5-bank-import.md): queued as edits, so they are saved and shown.
    const [autoSkipped] = useState(() => (initial.status === 'REVIEW' ? skipPossibleDuplicates(initial.rows) : []));
    const session = useReviewSession(initial, autoSkipped);
    const imp = session.current;
    const rows = session.rows;
    const readOnly = imp.status !== 'REVIEW';
    const account = accounts?.find(a => a.id === imp.accountId);

    const loadUsage = useCallback(() => categoriesApi.usage(90), []);
    const usageRows = useLoad(loadUsage).data;
    const usage = useMemo(() => rollUpUsage(usageRows ?? [], categories), [usageRows, categories]);
    const categoryIndex = useMemo(() => indexCategories(categories), [categories]);

    const refusedIds = useMemo(() => new Set(session.refused.keys()), [session.refused]);
    // A category or account that is gone: reload them so the pickers stop offering it.
    const goneCount = useMemo(() => [...session.refused.values()].filter(r => r.code === 'GONE').length, [session.refused]);
    useEffect(() => {
        if (goneCount > 0) changed();
    }, [goneCount, changed]);
    const [filter, setFilter] = useState<ReviewFilter>(() =>
        initial.status === 'REVIEW' && initial.counts.pending > 0 ? 'pending' : 'all',
    );
    // Rows stay in the list they were shown in until the filter changes, so a row doesn't vanish while being edited.
    const [sticky, setSticky] = useState<Set<number>>(
        () => new Set(initial.rows.filter(r => matchesFilter(r, filter, new Set())).map(r => r.id)),
    );
    const [page, setPage] = useState(1);
    const [selectedId, setSelectedId] = useState<number | null>(null);
    const [editorOpen, setEditorOpen] = useState(false);
    const [focusCategory, setFocusCategory] = useState(0);
    const [categoryTouched, setCategoryTouched] = useState<Set<number>>(() => new Set());
    const [rememberOn, setRememberOn] = useState<Set<number>>(() => new Set());
    // Categories set aside when a row became a transfer, brought back if it goes back to an expense or income.
    const parkedCategories = useRef(new Map<number, number>());
    const [highlighted, setHighlighted] = useState<Set<number>>(() => new Set());
    const [problem, setProblem] = useState<CommitProblem | null>(null);
    const [confirming, setConfirming] = useState(false);
    const [committing, setCommitting] = useState(false);
    const [showAutoSkipped, setShowAutoSkipped] = useState(autoSkipped.length > 0);
    const [showKeys, setShowKeys] = useState(false);
    const [quickOpen, setQuickOpen] = useState(false);
    // Asked on its own once per import and browser tab (docs/jev-suggestions.md); the call starts in the effect below.
    const [jev, setJev] = useState<JevState>(() => {
        const asked = readAsked(initial.id);
        return shouldAutoSuggest(initial, asked) ? { phase: 'asking' } : { phase: 'idle', asked };
    });
    const autoAsked = useRef(false);
    // The editor's state when Jev answers (the answer handler was created earlier, with an older render's values).
    const editorOpenNow = useRef(editorOpen);
    useEffect(() => {
        editorOpenNow.current = editorOpen;
    }, [editorOpen]);

    const visible = useMemo(
        () => rows.filter(r => matchesFilter(r, filter, refusedIds) || sticky.has(r.id) || highlighted.has(r.id)),
        [rows, filter, refusedIds, sticky, highlighted],
    );
    const counts = useMemo(() => filterCounts(rows, refusedIds), [rows, refusedIds]);
    const pages = Math.max(1, Math.ceil(visible.length / PAGE_SIZE));
    const currentPage = Math.min(page, pages);
    const pageRows = visible.slice((currentPage - 1) * PAGE_SIZE, currentPage * PAGE_SIZE);
    const selectedIndex = visible.findIndex(r => r.id === selectedId);

    /** Shows a filter; the rows in it now (of `list`), and `keep`, stay listed until the filter changes again. */
    const chooseFilter = (next: ReviewFilter, keep: Iterable<number> = [], list: BankImportRow[] = rows) => {
        setFilter(next);
        setSticky(new Set([...list.filter(r => matchesFilter(r, next, refusedIds)).map(r => r.id), ...keep]));
        setPage(1);
    };

    const select = useCallback(
        (id: number | null, list: BankImportRow[] = visible) => {
            setSelectedId(id);
            const index = id == null ? -1 : list.findIndex(r => r.id === id);
            if (index >= 0) setPage(Math.floor(index / PAGE_SIZE) + 1);
        },
        [visible],
    );

    // Keep the selected row in view as the keyboard moves it.
    useEffect(() => {
        if (selectedId != null) document.getElementById(rowDomId(selectedId))?.scrollIntoView({ block: 'nearest' });
    }, [selectedId, currentPage]);

    // --- Row actions ---

    const advanceFrom = (row: BankImportRow) => {
        const index = visible.findIndex(r => r.id === row.id);
        const next = visible[index + 1] ?? null;
        if (next) select(next.id);
    };

    const setStatus = (row: BankImportRow, status: RowStatus) => {
        if (status === 'ACCEPTED' && !canAccept(row)) {
            select(row.id);
            setEditorOpen(true);
            notifications.show({ message: t('bankImport.review.pickAccountFirst'), color: 'orange' });
            return;
        }
        session.edit([changeRow(row, { status })]);
    };

    /** "Remember" goes off for a row that can no longer be remembered (a transfer, no category). */
    const forgetRemember = (rowId: number) =>
        setRememberOn(previous => {
            if (!previous.has(rowId)) return previous;
            const next = new Set(previous);
            next.delete(rowId);
            return next;
        });

    const change = (row: BankImportRow, rowChange: RowChange) => {
        if (rowChange.kind === 'TRANSFER') forgetRemember(row.id);
        const next =
            rowChange.kind === undefined ? rowChange : { ...rowChange, ...switchKind(row, rowChange.kind, parkedCategories.current) };
        session.edit([changeRow(row, next, rowChange.kind === undefined && rememberOn.has(row.id))]);
    };

    const setCategory = (row: BankImportRow, categoryId: number | null) => {
        setCategoryTouched(previous => new Set(previous).add(row.id));
        if (categoryId == null) forgetRemember(row.id);
        const remember = rememberOn.has(row.id) && categoryId != null;
        session.edit([changeRow(row, { categoryId }, remember)]);
    };

    const setRemember = (row: BankImportRow, on: boolean) => {
        setRememberOn(previous => {
            const next = new Set(previous);
            if (on) next.add(row.id);
            else next.delete(row.id);
            return next;
        });
        session.edit([on ? changeRow(row, {}, true) : { ...changeRow(row, {}), remember: false }]);
    };

    const actions: RowActions = { setStatus, change, setCategory, setRemember, revert: row => session.revert(row.id) };

    const transferAccounts = useMemo(
        () => (accounts ?? []).filter(a => !a.archived && a.id !== imp.accountId && (!account || a.currency === account.currency)),
        [accounts, imp.accountId, account],
    );

    const context: RowsContext = {
        readOnly,
        account,
        transferAccounts,
        accounts: accounts ?? [],
        categories: categories ?? [],
        categoryIndex,
        usage,
        tags: tags ?? [],
        refused: session.refused,
        remembered: session.remembered,
        rememberOn,
        categoryTouched,
        highlighted,
        actions,
    };

    // --- Jev ---

    /**
     * Calls `/suggest` and lays the answer over the page: rows the user touched in this visit keep the user's choice.
     * It waits for a save that is running, so an older PATCH answer can't overwrite the suggestions afterwards.
     */
    const requestSuggestions = async () => {
        const touchedBefore = session.touchedIds().size;
        try {
            const result = await bankImportsApi.suggestCategories(imp.id);
            await session.settled();
            const merged = mergeSuggestions(session.latest(), result.bankImport, session.touchedIds());
            session.replace(merged);
            setJev({
                phase: 'done',
                asked: result.asked,
                suggested: result.suggested,
                failed: result.failed,
                problem: result.problem,
                notAsked: result.notAsked,
                unsure: merged.rows.filter(isUnsure).length,
            });
            // Opens on its own only if it won't interrupt: otherwise the banner offers it.
            if (
                result.suggested > 0 &&
                merged.status === 'REVIEW' &&
                merged.rows.some(r => r.status === 'PENDING') &&
                mayAutoOpenQuickReview(editorOpenNow.current, touchedBefore, session.touchedIds().size)
            ) {
                setQuickOpen(true);
            }
        } catch (err) {
            const message = onApiError(err);
            setJev(
                message == null
                    ? { phase: 'idle', asked: true }
                    : { phase: 'error', message, busy: errorCode(err) === 'SUGGESTION_RUNNING' },
            );
        }
    };

    const askJev = () => {
        markAsked(imp.id);
        setJev({ phase: 'asking' });
        void requestSuggestions();
    };

    const autoSuggest = useEffectEvent(() => {
        if (autoAsked.current || jev.phase !== 'asking') return;
        autoAsked.current = true;
        // The key goes in before the call, so a reload while Jev is answering doesn't ask twice.
        markAsked(imp.id);
        void requestSuggestions();
    });
    useEffect(() => autoSuggest(), []);

    const jevRows = useMemo(() => rows.filter(jevEligible).length, [rows]);

    // --- Keyboard: ↑/↓ move, Enter opens, a accepts, s skips, c picks the category, r remembers, Esc closes ---

    useEffect(() => {
        const onKey = (event: KeyboardEvent) => {
            if (quickOpen || event.defaultPrevented || event.ctrlKey || event.metaKey || event.altKey) return;
            const target = event.target as HTMLElement | null;
            if (target?.closest('input, textarea, select, [contenteditable="true"], [role="dialog"], [role="listbox"]')) return;
            if (visible.length === 0) return;
            const row = selectedIndex >= 0 ? visible[selectedIndex] : null;
            const move = (delta: number) => {
                event.preventDefault();
                const index = selectedIndex < 0 ? (delta > 0 ? 0 : visible.length - 1) : selectedIndex + delta;
                const next = visible[Math.max(0, Math.min(visible.length - 1, index))];
                select(next.id);
                document.getElementById(rowDomId(next.id))?.focus({ preventScroll: true });
            };
            switch (event.key) {
                case 'ArrowDown':
                case 'j':
                    return move(1);
                case 'ArrowUp':
                case 'k':
                    return move(-1);
                case 'Enter':
                    if (row && (target === document.body || target?.hasAttribute('data-bank-row'))) {
                        event.preventDefault();
                        setEditorOpen(open => !open);
                    }
                    return;
                case 'Escape':
                    if (editorOpen) setEditorOpen(false);
                    return;
            }
            if (!row || readOnly) return;
            switch (event.key) {
                case 'a':
                    event.preventDefault();
                    if (canAccept(row)) advanceFrom(row);
                    return setStatus(row, 'ACCEPTED');
                case 's':
                    event.preventDefault();
                    advanceFrom(row);
                    return setStatus(row, 'SKIPPED');
                case 'c':
                    event.preventDefault();
                    setEditorOpen(true);
                    setFocusCategory(n => n + 1);
                    return;
                case 'r':
                    if (canRemember(row) && !session.remembered.has(row.id)) {
                        event.preventDefault();
                        setCategoryTouched(previous => new Set(previous).add(row.id));
                        setRemember(row, !rememberOn.has(row.id));
                    }
                    return;
            }
        };
        document.addEventListener('keydown', onKey);
        return () => document.removeEventListener('keydown', onKey);
    });

    // --- Bulk actions ---

    const bulk = (items: ReturnType<typeof acceptReady>, done: string) => {
        if (items.length === 0) {
            notifications.show({ message: t('bankImport.bulk.nothing'), color: 'gray' });
            return;
        }
        session.edit(items);
        notifications.show({ message: done, color: 'teal' });
    };

    // --- Commit and discard ---

    /** Shows what a refused commit is about: the import is reloaded and the rows it names are brought forward. */
    const explainRefusal = async (err: ApiError, before: BankImportRow[]) => {
        const fresh = await bankImportsApi.get(imp.id);
        session.replace(fresh);
        const conflict = explainCommitError(err, before, fresh);
        const numbersOf = (ids: number[]) => fresh.rows.filter(r => ids.includes(r.id)).map(r => r.rowNumber);
        switch (conflict.type) {
            case 'closed':
                setProblem({ type: 'other', message: onApiError(err) ?? err.message, rows: [] });
                return;
            case 'transfers': {
                setHighlighted(new Set(conflict.rowIds));
                chooseFilter('duplicates', conflict.rowIds, fresh.rows);
                if (conflict.rowIds.length > 0) select(conflict.rowIds[0], fresh.rows.filter(r => r.status === 'DUPLICATE'));
                setProblem({ type: 'transfers', rows: numbersOf(conflict.rowIds) });
                return;
            }
            case 'pending': {
                const pending = fresh.rows.filter(r => r.status === 'PENDING');
                chooseFilter('pending', conflict.rowIds, fresh.rows);
                select(conflict.rowIds[0] ?? pending[0]?.id ?? null, pending);
                setProblem({ type: 'pending', count: fresh.counts.pending });
                return;
            }
            case 'rows':
                setHighlighted(new Set(conflict.rowIds));
                chooseFilter('all', conflict.rowIds, fresh.rows);
                if (conflict.rowIds.length > 0) select(conflict.rowIds[0], fresh.rows);
                setProblem({ type: 'other', message: onApiError(err) ?? err.message, rows: numbersOf(conflict.rowIds) });
        }
    };

    const commit = async () => {
        setCommitting(true);
        setProblem(null);
        try {
            if (!(await session.flush())) {
                setConfirming(false);
                const held = session.countRefused();
                if (held > 0) {
                    chooseFilter('errors');
                    setProblem({ type: 'held', count: held });
                }
                return;
            }
            const before = session.latest().rows;
            try {
                const done = await bankImportsApi.commit(imp.id);
                session.replace(done);
                setConfirming(false);
                setHighlighted(new Set());
                chooseFilter('all', [], done.rows);
                changed();
                notifications.show({ message: t('bankImport.commit.done', { count: done.counts.accepted }), color: 'teal' });
            } catch (err) {
                setConfirming(false);
                // A 409 (rows to look at, import closed) or an invalid accepted row: both name the rows.
                if (err instanceof ApiError && (err.status === 409 || err.code === 'ROW_INVALID')) {
                    await explainRefusal(err, before);
                    return;
                }
                const message = onApiError(err);
                if (message) notifications.show({ title: t('bankImport.commit.failed'), message, color: 'red', autoClose: 10000 });
            }
        } catch (err) {
            const message = onApiError(err);
            if (message) notifications.show({ message, color: 'red' });
        } finally {
            setCommitting(false);
        }
    };

    const confirmDiscard = () =>
        modals.openConfirmModal({
            title: t('bankImport.discard.title'),
            children: <Text size="sm">{t('bankImport.discard.confirm', { file: imp.fileName ?? '' })}</Text>,
            labels: { confirm: t('bankImport.discard.submit'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await bankImportsApi.discard(imp.id);
                    notifications.show({ message: t('bankImport.discard.done'), color: 'gray' });
                    navigate(PATHS.bankImport);
                } catch (err) {
                    const message = onApiError(err);
                    if (message) notifications.show({ message, color: 'red' });
                }
            },
        });

    const statusCounts = useMemo(() => {
        const result = { PENDING: 0, ACCEPTED: 0, SKIPPED: 0, DUPLICATE: 0 } as Record<RowStatus, number>;
        for (const r of rows) result[r.status]++;
        return result;
    }, [rows]);
    const unsureCount = counts.unsure;
    // A built-in format (the detected one with Automatic) is a badge; a saved mapping stays in the line below by name.
    const builtInFormat = imp.format !== 'GENERIC';

    return (
        <Stack gap="md">
            <BackLink />
            <Group justify="space-between" align="flex-start" wrap="wrap" gap="sm">
                <Stack gap={2} miw={0}>
                    <Group gap="xs" wrap="wrap">
                        <Title order={1} size="h2" style={{ overflowWrap: 'anywhere' }}>
                            {imp.fileName ?? t('bankImport.history.noName')}
                        </Title>
                        <Badge color={IMPORT_STATUS_COLOR[imp.status]} variant="light">
                            {t(`bankImport.status.${imp.status}`)}
                        </Badge>
                        {builtInFormat && (
                            <Badge
                                color="gray"
                                variant="outline"
                                title={t('bankImport.review.formatBadge', { format: t(`bankImport.presets.${imp.format}`) })}
                            >
                                {t(`bankImport.presets.${imp.format}`)}
                            </Badge>
                        )}
                    </Group>
                    <Text size="sm" c="dimmed">
                        {builtInFormat
                            ? t('bankImport.review.metaDetected', {
                                  account: account?.name ?? `#${imp.accountId}`,
                                  date: fmt.dateTime(imp.uploadedAt),
                              })
                            : t('bankImport.review.meta', {
                                  account: account?.name ?? `#${imp.accountId}`,
                                  format: formatName(t, imp.mappingName, imp.preset),
                                  date: fmt.dateTime(imp.uploadedAt),
                              })}
                    </Text>
                </Stack>
                {!readOnly && (
                    <Group gap="xs">
                        <SaveState session={session} />
                        <Button variant="subtle" color="red" leftSection={<IconTrash size={16} />} onClick={confirmDiscard}>
                            {t('bankImport.discard.button')}
                        </Button>
                        <Button leftSection={<IconCheck size={18} />} onClick={() => setConfirming(true)} loading={committing}>
                            {t('bankImport.commit.button')}
                        </Button>
                    </Group>
                )}
            </Group>

            <SimpleGrid cols={{ base: 2, sm: 4, lg: 7 }} spacing="xs">
                <Stat label={t('bankImport.summary.read')} value={imp.rowsRead} />
                <Stat label={t('bankImport.summary.pending')} value={statusCounts.PENDING} color={statusCounts.PENDING > 0 ? 'yellow' : undefined} />
                <Stat
                    label={t('bankImport.summary.unsure')}
                    value={unsureCount}
                    color={unsureCount > 0 ? 'orange' : undefined}
                    hint={t('bankImport.summary.unsureHint')}
                />
                <Stat label={t('bankImport.summary.accepted')} value={statusCounts.ACCEPTED} color="teal" />
                <Stat label={t('bankImport.summary.skipped')} value={statusCounts.SKIPPED} />
                <Stat label={t('bankImport.summary.duplicates')} value={statusCounts.DUPLICATE} color={statusCounts.DUPLICATE > 0 ? 'orange' : undefined} />
                <Stat
                    label={t('bankImport.summary.leftOut')}
                    value={imp.rowsSkipped + imp.errors.length}
                    hint={t('bankImport.summary.leftOutHint', { skipped: imp.rowsSkipped, errors: imp.errors.length })}
                />
            </SimpleGrid>

            {session.saveError && (
                <ErrorAlert title={t('bankImport.save.failed')} message={session.saveError} onRetry={() => void session.flush()} />
            )}
            {problem && <ProblemAlert problem={problem} onClose={() => setProblem(null)} />}
            {readOnly && imp.status === 'COMMITTED' && <CommittedSummary imp={imp} />}
            {imp.reconciliation && <ReconciliationCard imp={imp} />}
            {showAutoSkipped && !readOnly && (
                <Alert
                    color="orange"
                    variant="light"
                    icon={<IconAlertTriangle size={18} />}
                    withCloseButton
                    closeButtonLabel={t('common.close')}
                    onClose={() => setShowAutoSkipped(false)}
                >
                    <Stack gap={4} align="flex-start">
                        <Text size="sm">{t('bankImport.review.autoSkipped', { count: autoSkipped.length })}</Text>
                        <Button size="compact-xs" variant="light" color="orange" onClick={() => chooseFilter('possibleDuplicates')}>
                            {t('bankImport.review.showThem')}
                        </Button>
                    </Stack>
                </Alert>
            )}
            <FileIssues imp={imp} />
            {!readOnly &&
                (imp.assistantAvailable ? (
                    <JevBanner
                        state={jev}
                        pending={statusCounts.PENDING}
                        onDismiss={() => setJev({ phase: 'idle', asked: true })}
                        onAskAgain={askJev}
                        onQuickReview={() => setQuickOpen(true)}
                    />
                ) : (
                    <Text size="xs" c="dimmed">
                        {t('bankImport.jev.disabled')}
                    </Text>
                ))}

            {!readOnly && (
                <Group gap="xs" wrap="wrap">
                    {statusCounts.PENDING > 0 && (
                        <Button
                            size="xs"
                            variant="filled"
                            leftSection={<IconListCheck size={16} />}
                            onClick={() => {
                                setEditorOpen(false);
                                setQuickOpen(true);
                            }}
                        >
                            {t('bankImport.quick.button', { pending: statusCounts.PENDING })}
                        </Button>
                    )}
                    {imp.assistantAvailable && (
                        <Tooltip label={t('bankImport.jev.askHint')} multiline w={280}>
                            <Button
                                size="xs"
                                variant="light"
                                color="violet"
                                leftSection={<IconSparkles size={16} />}
                                loading={jev.phase === 'asking'}
                                disabled={jevRows === 0 && !(jev.phase === 'done' && jev.notAsked > 0)}
                                onClick={askJev}
                            >
                                {jev.phase === 'idle' && !jev.asked ? t('bankImport.jev.ask') : t('bankImport.jev.askAgain')}
                            </Button>
                        </Tooltip>
                    )}
                    <Tooltip label={t('bankImport.bulk.acceptHint')} multiline w={280}>
                        <Button
                            size="xs"
                            variant="light"
                            color="teal"
                            leftSection={<IconChecks size={16} />}
                            onClick={() => {
                                const items = acceptReady(rows);
                                bulk(items, t('bankImport.bulk.accepted', { count: items.length }));
                            }}
                        >
                            {t('bankImport.bulk.accept')}
                        </Button>
                    </Tooltip>
                    <Button
                        size="xs"
                        variant="light"
                        color="gray"
                        leftSection={<IconPlayerSkipForward size={16} />}
                        onClick={() => {
                            const items = skipPossibleDuplicates(rows);
                            bulk(items, t('bankImport.bulk.skipped', { count: items.length }));
                        }}
                    >
                        {t('bankImport.bulk.skipDuplicates')}
                    </Button>
                    {!isMobile && (
                        <Button
                            size="xs"
                            variant="subtle"
                            color="gray"
                            leftSection={<IconKeyboard size={16} />}
                            onClick={() => setShowKeys(s => !s)}
                            aria-expanded={showKeys}
                        >
                            {t('bankImport.keys.button')}
                        </Button>
                    )}
                </Group>
            )}
            {showKeys && !isMobile && (
                <Text size="xs" c="dimmed">
                    {t('bankImport.keys.help')}
                </Text>
            )}

            <ScrollArea type="auto" offsetScrollbars>
                <Chip.Group multiple={false} value={filter} onChange={value => chooseFilter(value as ReviewFilter)}>
                    <Group gap={6} wrap={isMobile ? 'nowrap' : 'wrap'} pb={4} role="group" aria-label={t('bankImport.filters.label')}>
                        {REVIEW_FILTERS.map(f => (
                            <Chip key={f} value={f} size="sm" variant="outline" color={f === 'errors' ? 'red' : f === 'unsure' ? 'orange' : undefined}>
                                {t(`bankImport.filters.${f}`)} ({counts[f]})
                            </Chip>
                        ))}
                    </Group>
                </Chip.Group>
            </ScrollArea>

            {visible.length === 0 ? (
                <Card withBorder>
                    <Text c="dimmed" size="sm" ta="center">
                        {filter === 'pending' && rows.length > 0 ? t('bankImport.review.allReviewed') : t('bankImport.review.noRows')}
                    </Text>
                </Card>
            ) : isMobile ? (
                <ReviewCards
                    rows={pageRows}
                    selectedId={selectedId}
                    editorOpen={editorOpen}
                    focusCategory={focusCategory}
                    onSelect={id => select(id)}
                    onToggle={id => {
                        setEditorOpen(open => (id === selectedId ? !open : true));
                        select(id);
                    }}
                    context={context}
                />
            ) : (
                <ReviewTable
                    rows={pageRows}
                    selectedId={selectedId}
                    editorOpen={editorOpen}
                    focusCategory={focusCategory}
                    onSelect={id => select(id)}
                    onToggle={id => {
                        setEditorOpen(open => (id === selectedId ? !open : true));
                        select(id);
                    }}
                    context={context}
                />
            )}
            {pages > 1 && (
                <Group justify="center">
                    <Pagination total={pages} value={currentPage} onChange={setPage} size="sm" />
                </Group>
            )}

            <QuickReview opened={quickOpen} onClose={() => setQuickOpen(false)} rows={rows} context={context} />

            <Modal opened={confirming} onClose={() => !committing && setConfirming(false)} title={t('bankImport.commit.title')}>
                <CommitConfirm
                    rows={rows}
                    committing={committing}
                    onCancel={() => setConfirming(false)}
                    onConfirm={() => void commit()}
                    onShowPending={() => {
                        setConfirming(false);
                        const pending = rows.filter(r => r.status === 'PENDING');
                        chooseFilter('pending');
                        select(pending[0]?.id ?? null, pending);
                    }}
                />
            </Modal>
        </Stack>
    );
}

/** What Jev is doing or did: a loader while it answers, then how many rows it suggested and anything that went wrong. */
function JevBanner({
    state,
    pending,
    onDismiss,
    onAskAgain,
    onQuickReview,
}: {
    state: JevState;
    /** Rows still pending: the banner offers the quick review while there are some. */
    pending: number;
    onDismiss: () => void;
    onAskAgain: () => void;
    onQuickReview: () => void;
}) {
    const { t } = useTranslation();
    switch (state.phase) {
        case 'idle':
            return null;
        case 'asking':
            return (
                <Alert color="violet" variant="light" icon={<Loader size={16} color="violet" />} role="status">
                    <Text size="sm">{t('bankImport.jev.asking')}</Text>
                </Alert>
            );
        case 'error':
            return (
                <Alert
                    color={state.busy ? 'violet' : 'orange'}
                    variant="light"
                    icon={state.busy ? <IconSparkles size={18} /> : <IconAlertTriangle size={18} />}
                    title={state.busy ? undefined : t('bankImport.jev.failed')}
                    withCloseButton
                    closeButtonLabel={t('common.close')}
                    onClose={onDismiss}
                >
                    <Text size="sm">{state.message}</Text>
                </Alert>
            );
        case 'done': {
            const missing = state.problem != null || state.failed > 0;
            return (
                <Stack gap="xs">
                    <Alert
                        color={state.suggested > 0 ? 'violet' : 'gray'}
                        variant="light"
                        icon={<IconSparkles size={18} />}
                        withCloseButton
                        closeButtonLabel={t('common.close')}
                        onClose={onDismiss}
                        role="status"
                    >
                        <Stack gap="xs" align="flex-start">
                            <Text size="sm">
                                {state.asked === 0
                                    ? t('bankImport.jev.nothingAsked')
                                    : state.unsure > 0
                                      ? t('bankImport.jev.resultUnsure', { suggested: state.suggested, asked: state.asked, unsure: state.unsure })
                                      : t('bankImport.jev.result', { suggested: state.suggested, asked: state.asked })}
                            </Text>
                            {state.notAsked > 0 && (
                                <Text size="sm">{t('bankImport.jev.notAsked', { count: state.notAsked })}</Text>
                            )}
                            {(pending > 0 || state.notAsked > 0) && (
                                <Group gap="xs">
                                    {pending > 0 && (
                                        <Button size="compact-sm" color="violet" leftSection={<IconListCheck size={14} />} onClick={onQuickReview}>
                                            {t('bankImport.quick.title')}
                                        </Button>
                                    )}
                                    {state.notAsked > 0 && (
                                        <Button size="compact-sm" variant="light" color="violet" leftSection={<IconSparkles size={14} />} onClick={onAskAgain}>
                                            {t('bankImport.jev.askAgain')}
                                        </Button>
                                    )}
                                </Group>
                            )}
                        </Stack>
                    </Alert>
                    {missing && (
                        <Alert color="orange" variant="light" icon={<IconAlertTriangle size={18} />} title={t('bankImport.jev.problemTitle')}>
                            <Stack gap={4}>
                                {state.problem && <Text size="sm">{state.problem}</Text>}
                                {state.failed > 0 && <Text size="sm">{t('bankImport.jev.failedRows', { count: state.failed })}</Text>}
                            </Stack>
                        </Alert>
                    )}
                </Stack>
            );
        }
    }
}

function Stat({ label, value, color, hint }: { label: string; value: number; color?: string; hint?: string }) {
    const content = (
        <Card withBorder padding="xs">
            <Text size="xs" c="dimmed">
                {label}
            </Text>
            <Text fw={700} fz="lg" c={color} style={NUMERIC_CELL}>
                <CountUp value={value} format={count => String(Math.round(count ?? 0))} amount={false} />
            </Text>
        </Card>
    );
    return hint ? (
        <Tooltip label={hint} multiline w={240}>
            {content}
        </Tooltip>
    ) : (
        content
    );
}

function SaveState({ session }: { session: ReturnType<typeof useReviewSession> }) {
    const { t } = useTranslation();
    if (session.saveError) {
        return (
            <Badge color="red" variant="light" leftSection={<IconAlertTriangle size={12} />}>
                {t('bankImport.save.error', { count: session.unsaved })}
            </Badge>
        );
    }
    if (session.saving) {
        return (
            <Badge color="blue" variant="light" leftSection={<Loader size={10} />} role="status">
                {t('bankImport.save.saving')}
            </Badge>
        );
    }
    if (session.unsaved > 0) {
        return (
            <Badge color="gray" variant="light" leftSection={<IconCloudUpload size={12} />} role="status">
                {t('bankImport.save.waiting', { count: session.unsaved })}
            </Badge>
        );
    }
    return (
        <Badge color="teal" variant="light" leftSection={<IconCloudCheck size={12} />} role="status">
            {t('bankImport.save.saved')}
        </Badge>
    );
}

function ProblemAlert({ problem, onClose }: { problem: CommitProblem; onClose: () => void }) {
    const { t } = useTranslation();
    let title: string;
    let body: string;
    switch (problem.type) {
        case 'pending':
            title = t('bankImport.commit.pendingTitle');
            body = t('bankImport.commit.pending', { count: problem.count });
            break;
        case 'transfers':
            title = t('bankImport.commit.transfersTitle');
            body = t('bankImport.commit.transfers', { count: problem.rows.length, rows: problem.rows.join(', ') });
            break;
        case 'held':
            title = t('bankImport.commit.heldTitle');
            body = t('bankImport.commit.held', { count: problem.count });
            break;
        case 'other':
            title = t('bankImport.commit.failed');
            body =
                problem.rows.length > 0
                    ? `${problem.message} ${t('bankImport.commit.rowsList', { rows: problem.rows.join(', ') })}`
                    : problem.message;
    }
    return (
        <Alert color="orange" variant="light" icon={<IconAlertTriangle size={18} />} title={title}>
            <Group justify="space-between" wrap="nowrap" align="flex-start">
                <Text size="sm">{body}</Text>
                <CloseButton aria-label={t('common.close')} onClick={onClose} />
            </Group>
        </Alert>
    );
}

function CommittedSummary({ imp }: { imp: BankImport }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    return (
        <Alert color="teal" variant="light" icon={<IconCheck size={18} />} title={t('bankImport.commit.committedTitle')}>
            <Text size="sm">
                {t('bankImport.commit.committed', { count: imp.counts.accepted, date: fmt.dateTime(imp.committedAt) })}{' '}
                <Anchor component={Link} to={PATHS.transactions} size="sm">
                    {t('nav.transactions')}
                </Anchor>
            </Text>
        </Alert>
    );
}

function ReconciliationCard({ imp }: { imp: BankImport }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { accounts } = useData();
    const rec = imp.reconciliation;
    if (!rec) return null;
    const currency = accounts?.find(a => a.id === imp.accountId)?.currency ?? 'EUR';
    if (rec.difference == null) {
        return (
            <Text size="sm" c="dimmed">
                {t('bankImport.reconciliation.before', { date: fmt.date(rec.date), amount: fmt.money(rec.statementBalance, currency) })}
            </Text>
        );
    }
    if (rec.difference === 0) {
        return (
            <Alert color="teal" variant="light" icon={<IconScale size={18} />}>
                {t('bankImport.reconciliation.matches', { date: fmt.date(rec.date), amount: fmt.money(rec.statementBalance, currency) })}
            </Alert>
        );
    }
    const target = `${PATHS.liquidity}?balance=${imp.accountId}&value=${rec.statementBalance}&date=${rec.date}`;
    return (
        <Alert color="orange" variant="light" icon={<IconScale size={18} />} title={t('bankImport.reconciliation.title')}>
            <Stack gap="xs" align="flex-start">
                <Text size="sm">
                    {t('bankImport.reconciliation.differs', {
                        date: fmt.date(rec.date),
                        statement: fmt.money(rec.statementBalance, currency),
                        maney: fmt.money(rec.maneyBalance, currency),
                    })}{' '}
                    <Text span fw={700} c={gainColor(rec.difference)}>
                        {t('bankImport.reconciliation.difference', { amount: fmt.signedMoney(rec.difference, currency) })}
                    </Text>
                </Text>
                <Text size="xs" c="dimmed">
                    {t('bankImport.reconciliation.hint')}
                </Text>
                <Button component={Link} to={target} size="xs" variant="light" color="orange" leftSection={<IconScale size={14} />}>
                    {t('accounts.balance.title')}
                </Button>
            </Stack>
        </Alert>
    );
}

function FileIssues({ imp }: { imp: BankImport }) {
    const { t } = useTranslation();
    if (imp.errors.length === 0 && imp.warnings.length === 0) return null;
    const section = (value: string, title: string, issues: BankImport['errors'], color: string) =>
        issues.length > 0 && (
            <Accordion.Item value={value}>
                <Accordion.Control>
                    <Text c={color} fw={600} size="sm">
                        {title} ({issues.length})
                    </Text>
                </Accordion.Control>
                <Accordion.Panel>
                    <List size="sm" spacing={2}>
                        {issues.map((issue, index) => (
                            <List.Item key={index}>
                                {issue.row === 0 ? issue.message : t('import.row', { row: issue.row, message: issue.message })}
                            </List.Item>
                        ))}
                    </List>
                </Accordion.Panel>
            </Accordion.Item>
        );
    return (
        <Accordion variant="contained" multiple>
            {section('errors', t('bankImport.issues.errors'), imp.errors, 'red')}
            {section('warnings', t('bankImport.issues.warnings'), imp.warnings, 'orange')}
        </Accordion>
    );
}

function CommitConfirm({
    rows,
    committing,
    onCancel,
    onConfirm,
    onShowPending,
}: {
    rows: BankImportRow[];
    committing: boolean;
    onCancel: () => void;
    onConfirm: () => void;
    onShowPending: () => void;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const accepted = rows.filter(r => r.status === 'ACCEPTED');
    const pending = rows.filter(r => r.status === 'PENDING').length;
    const skipped = rows.filter(r => r.status === 'SKIPPED').length;
    const duplicates = rows.filter(r => r.status === 'DUPLICATE').length;
    const byKind = (kind: BankImportRow['kind']) => accepted.filter(r => r.kind === kind);
    const net = Math.round(accepted.reduce((sum, r) => sum + r.amount, 0) * 100) / 100;
    const uncategorized = accepted.filter(isUncategorized).length;
    const currency = rows[0]?.currency ?? 'EUR';
    return (
        <Stack gap="sm">
            {pending > 0 ? (
                <Alert color="yellow" variant="light" icon={<IconAlertTriangle size={18} />}>
                    <Stack gap="xs" align="flex-start">
                        <Text size="sm">{t('bankImport.commit.pending', { count: pending })}</Text>
                        <Button size="xs" variant="light" color="yellow" onClick={onShowPending}>
                            {t('bankImport.commit.showPending')}
                        </Button>
                    </Stack>
                </Alert>
            ) : (
                <Text size="sm">{t('bankImport.commit.intro', { count: accepted.length })}</Text>
            )}
            <List size="sm" spacing={2}>
                <List.Item>{t('bankImport.commit.expenses', { count: byKind('EXPENSE').length })}</List.Item>
                <List.Item>{t('bankImport.commit.incomes', { count: byKind('INCOME').length })}</List.Item>
                <List.Item>{t('bankImport.commit.transferCount', { count: byKind('TRANSFER').length })}</List.Item>
                <List.Item>{t('bankImport.commit.net', { amount: fmt.signedMoney(net, currency) })}</List.Item>
                <List.Item>{t('bankImport.commit.leftOut', { skipped, duplicates })}</List.Item>
            </List>
            {uncategorized > 0 && (
                <Text size="sm" c="orange">
                    {t('bankImport.commit.uncategorized', { count: uncategorized })}
                </Text>
            )}
            <Text size="xs" c="dimmed">
                {t('bankImport.commit.final')}
            </Text>
            <Group justify="flex-end">
                <Button variant="default" onClick={onCancel} disabled={committing}>
                    {t('common.cancel')}
                </Button>
                <Button onClick={onConfirm} loading={committing} disabled={pending > 0}>
                    {t('bankImport.commit.submit', { count: accepted.length })}
                </Button>
            </Group>
        </Stack>
    );
}
