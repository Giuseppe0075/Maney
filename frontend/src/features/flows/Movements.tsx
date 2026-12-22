import { Fragment, useDeferredValue, useEffect, useRef } from 'react';
import { IconArrowsLeftRight, IconChartLine, IconRepeat, IconScale, IconSearch, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { useCompose } from '../../app/compose';
import { useAccounts, useAllTrades, useCategories, useCategoryIndex, useMovements, useTags } from '../../data/queries';
import { useApiError } from '../../data/useApiError';
import { TRANSACTION_KINDS, isTradeKind, visibleNote, type Transaction, type TransactionKind } from '../../types/ledger';
import { categoryEmoji, categoryOptions, categoryPath } from '../../utils/categories';
import { periodRange } from '../../utils/flows';
import { useFormat } from '../../utils/format';
import { Button } from '../../ui/Button';
import { cx } from '../../ui/cx';
import { ComboField, SelectField } from '../../ui/Field';
import { Empty, LoadError, LoadingRows } from '../../ui/States';
import type { FlowState } from './state';

const ALL = 'all';

/** The movements behind whatever the page shows: same period, same filters, newest first. */
export function Movements({ state, update }: { state: FlowState; update: (change: Partial<FlowState>) => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const showError = useApiError();
    const { data: accounts } = useAccounts();
    const { data: categories } = useCategories();
    const { data: tags } = useTags();
    const q = useDeferredValue(state.q.trim());
    const range = periodRange(state.period);
    const { data, error, isPending, isPlaceholderData, hasNextPage, isFetchingNextPage, fetchNextPage, refetch } = useMovements({
        from: state.day ?? range.from,
        to: state.day ?? range.to,
        categoryId: state.category ?? undefined,
        accountId: state.account ?? undefined,
        kind: state.kind ?? undefined,
        tag: state.tag ?? undefined,
        q: q || undefined,
    });
    const rows = data?.pages.flatMap(page => page.items) ?? [];
    const count = data?.pages[0]?.totalItems ?? 0;
    const filtered = state.category != null || state.account != null || state.kind != null || state.tag != null || state.day != null || state.q !== '';

    // The next page loads as the end of the list comes near.
    const end = useRef<HTMLDivElement>(null);
    useEffect(() => {
        const node = end.current;
        if (!node || !hasNextPage) return;
        const observer = new IntersectionObserver(([entry]) => entry.isIntersecting && !isFetchingNextPage && void fetchNextPage(), { rootMargin: '600px' });
        observer.observe(node);
        return () => observer.disconnect();
    }, [hasNextPage, isFetchingNextPage, fetchNextPage]);

    return (
        <>
            <div className="mb-5 flex flex-wrap gap-2">
                <label className="flex h-10 min-w-48 flex-1 items-center gap-2 rounded-full bg-fill px-4 focus-within:outline-2 focus-within:outline-ink md:max-w-xs">
                    <IconSearch size={17} className="shrink-0 text-ink-2" />
                    <span className="sr-only">{t('transactions.search')}</span>
                    <input type="search" value={state.q} onChange={event => update({ q: event.currentTarget.value })} placeholder={t('transactions.searchPlaceholder')} className="w-full min-w-0 bg-transparent text-base outline-none placeholder:text-ink-2 sm:text-sm" />
                </label>
                <SelectField
                    pill
                    quiet
                    label={t('transactions.kind')}
                    value={state.kind ?? ALL}
                    onChange={value => update({ kind: value === ALL ? null : (value as TransactionKind) })}
                    options={[{ value: ALL, label: t('flows.everyKind') }, ...TRANSACTION_KINDS.map(value => ({ value, label: t(`kinds.${value}`) }))]}
                />
                <SelectField
                    pill
                    quiet
                    label={t('transactions.account')}
                    value={state.account == null ? ALL : String(state.account)}
                    onChange={value => update({ account: value === ALL ? null : Number(value) })}
                    options={[{ value: ALL, label: t('flows.everyAccount') }, ...(accounts ?? []).map(a => ({ value: String(a.id), label: a.name }))]}
                />
                <ComboField
                    quiet
                    compact
                    clearable
                    className="w-52 [&_input]:h-10 [&_input]:rounded-full [&_input]:px-4 [&_input]:font-semibold [&_input]:placeholder:text-ink"
                    label={t('transactions.category')}
                    placeholder={t('flows.everyCategory')}
                    value={state.category == null ? null : String(state.category)}
                    onChange={value => update({ category: value == null ? null : Number(value) })}
                    options={categoryOptions(categories ?? null)}
                />
                {tags && tags.length > 0 && (
                    <SelectField
                        pill
                        quiet
                        label={t('transactions.tag')}
                        value={state.tag ?? ALL}
                        onChange={value => update({ tag: value === ALL ? null : value })}
                        options={[{ value: ALL, label: t('flows.everyTag') }, ...tags.map(tag => ({ value: tag.name, label: tag.name }))]}
                    />
                )}
                {state.day && (
                    <Button size="sm" className="h-10" onClick={() => update({ day: null })}>
                        {fmt.dayShort(state.day)}
                        <IconX size={15} />
                    </Button>
                )}
                {filtered && (
                    <Button size="sm" variant="ghost" className="h-10" onClick={() => update({ category: null, account: null, kind: null, tag: null, day: null, q: '' })}>
                        {t('transactions.clearFilters')}
                    </Button>
                )}
            </div>
            <p className="mb-1 text-sm text-ink-2" aria-live="polite">
                {data ? t('flows.count', { count }) : ' '}
            </p>
            {error ? (
                <LoadError message={showError(error) ?? ''} onRetry={() => void refetch()} />
            ) : isPending ? (
                <LoadingRows rows={8} />
            ) : rows.length === 0 ? (
                <Empty title={t(filtered ? 'transactions.emptyFiltered' : 'flows.emptyPeriod')} />
            ) : (
                <ol className={cx('transition-opacity', isPlaceholderData && 'opacity-60')}>
                    {rows.map((tx, i) => (
                        <Fragment key={tx.id}>
                            {tx.date !== rows[i - 1]?.date && <li className="sticky top-16 z-10 bg-bg pt-5 pb-1.5 text-sm font-semibold text-ink-2 md:top-18">{fmt.weekdayDayMonth(tx.date)}</li>}
                            <MovementRow tx={tx} />
                        </Fragment>
                    ))}
                </ol>
            )}
            <div ref={end} />
            {isFetchingNextPage && <LoadingRows rows={3} />}
        </>
    );
}

function MovementRow({ tx }: { tx: Transaction }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const compose = useCompose();
    const index = useCategoryIndex();
    const { data: accounts } = useAccounts();
    const { data: trades } = useAllTrades();
    const info = tx.categoryId == null ? undefined : index.get(tx.categoryId);
    const nameOf = (id: number | null) => accounts?.find(a => a.id === id)?.name;
    const trade = tx.tradeId == null ? undefined : trades?.find(x => x.id === tx.tradeId);
    const note = visibleNote(tx);
    const moves = tx.kind === 'TRANSFER' ? `${nameOf(tx.fromAccountId) ?? '—'} → ${nameOf(tx.toAccountId) ?? '—'}` : nameOf(tx.fromAccountId ?? tx.toAccountId);
    const category = info ? categoryPath(info) : isTradeKind(tx.kind) || tx.kind === 'TRANSFER' || tx.kind === 'ADJUSTMENT' ? t(`kinds.${tx.kind}`) : t('flows.uncategorized');
    const icon = categoryEmoji(info) ?? (tx.kind === 'TRANSFER' ? <IconArrowsLeftRight size={17} /> : isTradeKind(tx.kind) ? <IconChartLine size={17} /> : tx.kind === 'ADJUSTMENT' ? <IconScale size={17} /> : '·');
    const signed = tx.kind === 'TRANSFER' ? null : tx.fromAccountId != null ? -tx.amount : tx.amount;
    const detail = [note ? category : null, moves, ...tx.tags.map(tag => `#${tag}`), tx.counted ? null : t('flows.notCounted')].filter(Boolean).join(' · ');
    return (
        <li>
            <button
                type="button"
                onClick={() => (isTradeKind(tx.kind) ? trade && compose.open({ type: 'trade', edit: trade }) : compose.open({ type: 'movement', edit: tx }))}
                className="-mx-3 flex w-[calc(100%+1.5rem)] items-center gap-3 rounded-2xl px-3 py-2 text-left transition-colors hover:bg-fill"
            >
                <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-full bg-fill text-lg">
                    {icon}
                </span>
                <span className="min-w-0 flex-1">
                    <span className="flex items-center gap-1.5">
                        <span className="truncate font-medium">{note ?? category}</span>
                        {tx.recurring && <IconRepeat size={14} className="shrink-0 text-ink-2" aria-label={t('transactions.recurringBadge')} />}
                    </span>
                    <span className="block truncate text-[0.8125rem] text-ink-2">{detail}</span>
                </span>
                <span className={cx('num shrink-0 font-semibold', tx.kind === 'INCOME' && 'text-up')}>{signed == null ? fmt.money(tx.amount, tx.currency) : fmt.signedMoney(signed, tx.currency)}</span>
            </button>
        </li>
    );
}
