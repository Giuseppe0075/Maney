import { useEffect, useMemo, useState } from 'react';
import { IconArrowDown, IconChevronLeft, IconChevronRight, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../api/client';
import { PATHS } from '../app/paths';
import { useAccounts, useAllMovements, useBudgetProgress, useCashFlow, useCategoryIndex } from '../data/queries';
import { useApiError } from '../data/useApiError';
import { CategoryList } from '../features/flows/CategoryList';
import { FixedCosts } from '../features/flows/FixedCosts';
import { MonthStrip } from '../features/flows/MonthStrip';
import { Movements } from '../features/flows/Movements';
import { PaceChart } from '../features/flows/PaceChart';
import { River } from '../features/flows/River';
import { SpendingCalendar } from '../features/flows/SpendingCalendar';
import { useFlowState } from '../features/flows/state';
import { Inbox } from '../features/manage/Inbox';
import { addMonths, monthOf, today, useFormat } from '../utils/format';
import { fixedCosts, isYear, periodAs, periodRange, shiftPeriod, summarize } from '../utils/flows';
import { pace, spentByDay } from '../utils/story';
import { Button, IconButton, TextLink } from '../ui/Button';
import { Rolling } from '../ui/Rolling';
import { Section, Swatch } from '../ui/Section';
import { Segmented } from '../ui/Segmented';
import { Empty, LoadError, LoadingRows, Skeleton } from '../ui/States';

const FIXED_MONTHS = 6;

/** "Where does the money go?": a year or a month at a time, everything on the page follows the same period and filters. */
export function FlowsPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const showError = useApiError();
    const [state, update] = useFlowState();
    const [todayIso] = useState(today);
    const month = monthOf(todayIso);
    const { period, category, account } = state;
    const cashFlow = useCashFlow(account);
    const cash = cashFlow.data;
    const range = periodRange(period);
    const movements = useAllMovements(range.from, range.to, account);
    const recent = useAllMovements(`${addMonths(month, -FIXED_MONTHS)}-01`, todayIso, account);
    const { data: budgets } = useBudgetProgress(isYear(period) ? month : period);
    const { data: accounts } = useAccounts();
    const index = useCategoryIndex();

    const summary = useMemo(() => (cash ? summarize(cash, period) : null), [cash, period]);
    const fixed = useMemo(() => (recent.data ? fixedCosts(recent.data, todayIso) : null), [recent.data, todayIso]);
    const spending = useMemo(() => (recent.data ? pace(recent.data, todayIso) : null), [recent.data, todayIso]);
    const foreign = movements.data?.some(tx => tx.kind === 'EXPENSE' && tx.counted && tx.currency !== 'EUR') ?? false;
    const spent = useMemo(() => {
        const list = movements.data ?? [];
        if (category == null) return spentByDay(list);
        return spentByDay(list.filter(tx => tx.categoryId != null && (tx.categoryId === category || index.get(tx.categoryId)?.parent?.id === category)));
    }, [movements.data, category, index]);

    // A remembered or shared address may name an account that is no longer there: the page works without it.
    const accountGone = account != null && cashFlow.error instanceof ApiError && cashFlow.error.status === 404;
    useEffect(() => {
        if (accountGone) update({ account: null });
    });

    if (cashFlow.error && !cash && !accountGone) {
        return (
            <div className="page py-10">
                <LoadError message={showError(cashFlow.error) ?? ''} onRetry={() => void cashFlow.refetch()} />
            </div>
        );
    }

    const first = cash?.months[0];
    const previous = shiftPeriod(period, -1);
    const next = shiftPeriod(period, 1);
    const size = isYear(period) ? 4 : 7;
    const hasPrevious = first != null && previous >= first.slice(0, size);
    const hasNext = next <= month.slice(0, size);
    const periodName = isYear(period) ? period : `${fmt.monthName(Number(period.slice(5)))} ${period.slice(0, 4)}`;
    const ongoing = month.startsWith(period);
    const chosen = category == null ? undefined : index.get(category);
    // What the chosen category cost is the headline; what it brought in, if anything, is written next to it.
    const cost = category == null ? undefined : summary?.destinations.find(d => d.id === category);
    const received = category == null ? undefined : summary?.sources.find(s => s.id === category);
    const item = cost ?? received;
    const accountName = accounts?.find(a => a.id === account)?.name;
    const empty = summary != null && summary.income === 0 && summary.expense === 0;
    const fixedTotal = fixed?.reduce((sum, cost) => sum + cost.average, 0) ?? 0;
    const basis = summary && summary.comparedMonths > 0 ? (isYear(period) ? t('flows.versusYear', { year: previous }) : t('flows.versusMonths', { count: summary.comparedMonths })) : null;

    return (
        <>
            <div className="overflow-hidden bg-stage">
                <div className="page pt-4 md:pt-8">
                    <div className="flex flex-wrap items-center gap-3">
                        <Segmented
                            onStage
                            size="sm"
                            label={t('flows.period')}
                            value={isYear(period) ? 'year' : 'month'}
                            options={[
                                { value: 'year', label: t('flows.year') },
                                { value: 'month', label: t('flows.month') },
                            ]}
                            onChange={value => update({ period: periodAs(value, period, month) })}
                        />
                        <div className="flex items-center gap-1">
                            <IconButton label={t('flows.previous')} disabled={!hasPrevious} className="hover:bg-ink/8" onClick={() => update({ period: previous })}>
                                <IconChevronLeft size={20} />
                            </IconButton>
                            <h1 className="title min-w-20 text-center text-xl first-letter:uppercase">{periodName}</h1>
                            <IconButton label={t('flows.next')} disabled={!hasNext} className="hover:bg-ink/8" onClick={() => update({ period: next })}>
                                <IconChevronRight size={20} />
                            </IconButton>
                        </div>
                        {accountName && (
                            <Button size="sm" variant="stage" onClick={() => update({ account: null })} aria-label={t('flows.removeFilter', { name: accountName })}>
                                {accountName}
                                <IconX size={15} />
                            </Button>
                        )}
                    </div>
                    <div className="mt-5 flex min-h-32 flex-wrap items-end justify-between gap-x-12 gap-y-4">
                        {chosen ? (
                            <div>
                                <p className="stage-2 flex items-center gap-2 text-[0.9375rem] font-medium">
                                    {chosen.category.emoji} {chosen.category.name}
                                    <button type="button" aria-label={t('flows.removeFilter', { name: chosen.category.name })} onClick={() => update({ category: null })} className="stage-fill grid size-6 place-items-center rounded-full text-ink">
                                        <IconX size={13} />
                                    </button>
                                </p>
                                <p className="display mt-1 text-[clamp(2.5rem,10vw,4.75rem)]">{summary ? <Rolling text={fmt.money(item?.amount ?? 0)} /> : <Skeleton className="h-[1em] w-64" />}</p>
                                <p className="num mt-2 font-medium">
                                    {item?.usual != null && basis
                                        ? `${t(item.amount >= item.usual ? 'flows.moreThan' : 'flows.lessThan', { amount: fmt.money(Math.abs(item.amount - item.usual)) })} ${basis}`
                                        : ' '}
                                </p>
                                {cost && received && <p className="num stage-2 mt-1 font-medium">{t('flows.alsoReceived', { amount: fmt.money(received.amount) })}</p>}
                            </div>
                        ) : (
                            <div>
                                <p className="stage-2 text-[0.9375rem] font-medium">{summary && summary.saved < 0 ? t('flows.overspent') : t('flows.keptTitle')}</p>
                                <p className="display mt-1 text-[clamp(2.5rem,10vw,4.75rem)]">{summary ? <Rolling text={fmt.money(Math.abs(summary.saved))} /> : <Skeleton className="h-[1em] w-64" />}</p>
                                <p className="num mt-2 font-medium">
                                    {summary?.rate != null && summary.rate > 0 ? t('flows.rate', { rate: fmt.fraction(summary.rate, 0) }) : ongoing ? t('flows.ongoing') : ' '}
                                </p>
                            </div>
                        )}
                        <dl className="flex gap-x-8 pb-1">
                            {(['income', 'expense'] as const).map(side => (
                                <div key={side}>
                                    <dt className="stage-2 flex items-center gap-2 text-sm">
                                        <Swatch color={side === 'income' ? 'var(--in)' : 'var(--out)'} />
                                        {t(`flows.${side}`)}
                                    </dt>
                                    <dd className="num mt-0.5 text-lg font-semibold">{summary ? fmt.money(summary[side]) : <Skeleton className="h-6 w-28" />}</dd>
                                </div>
                            ))}
                        </dl>
                    </div>
                </div>
                <div className="mt-6">
                    {summary && !empty ? (
                        <River summary={summary} selected={category} onSelect={value => update({ category: value })} />
                    ) : (
                        <div className="page">{summary ? <p className="stage-2 py-20 text-lg">{t('flows.emptyPeriod')}</p> : <Skeleton className="h-96" />}</div>
                    )}
                </div>
                {cash && cash.months.length > 1 && (
                    <div className="pt-6 pb-4">
                        <MonthStrip cash={cash} period={period} onPeriod={value => update({ period: value })} />
                    </div>
                )}
            </div>

            <div className="page grid gap-x-16 gap-y-16 pt-12 md:pt-16 lg:grid-cols-2">
                <div className="empty:hidden lg:col-span-2">
                    <Inbox />
                </div>
                <Section title={t('flows.byCategory')} note={basis ? t('flows.basis', { basis }) + (ongoing ? ` ${t('flows.partial')}` : '') : undefined} action={<TextLink to={PATHS.budgets}>{t('manage.budgets.title')}</TextLink>}>
                    {summary && cash ? (
                        summary.destinations.length > 0 ? (
                            <CategoryList items={summary.destinations} total={summary.expense} cash={cash} period={period} budgets={budgets?.budgets ?? []} selected={category} onSelect={value => update({ category: value })} />
                        ) : (
                            <Empty title={t('flows.noExpenses')} />
                        )
                    ) : (
                        <LoadingRows rows={6} />
                    )}
                </Section>
                <div className="grid content-start gap-16">
                    {/* Only the month under way has a pace. */}
                    {period === month && category == null && spending && (
                        <Section title={t('flows.pace.title')} note={<PaceVerdict spending={spending} />}>
                            <PaceChart pace={spending} month={month} />
                        </Section>
                    )}
                    <Section title={t('flows.calendar')} note={[chosen ? t('flows.calendarOf', { name: chosen.category.name }) : null, foreign ? t('flows.calendarForeign') : null].filter(Boolean).join(' ') || undefined}>
                        <SpendingCalendar period={period} spent={spent} today={todayIso} day={state.day} onDay={day => update({ day })} />
                        {state.day && (
                            <a href="#movements" className="mt-4 inline-flex items-center gap-1.5 text-sm font-semibold underline underline-offset-4">
                                {t('flows.toMovements')}
                                <IconArrowDown size={15} />
                            </a>
                        )}
                    </Section>
                    {fixed && fixed.length > 0 && (
                        <Section
                            title={t('flows.fixed.title')}
                            note={t('flows.fixed.note', { amount: fmt.money(fixedTotal), count: fixed.length })}
                            action={<TextLink to={PATHS.recurring}>{t('manage.recurring.title')}</TextLink>}
                        >
                            <FixedCosts costs={fixed} />
                        </Section>
                    )}
                </div>
                <Section id="movements" className="lg:col-span-2" title={t('flows.movements')}>
                    <Movements state={state} update={update} />
                </Section>
            </div>
        </>
    );
}

function PaceVerdict({ spending }: { spending: ReturnType<typeof pace> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const now = spending.current[spending.current.length - 1];
    const usual = spending.usual?.[spending.today - 1];
    if (usual == null) return t('flows.pace.noUsual');
    const difference = now - usual;
    return (
        <>
            {t(difference > 0 ? 'flows.pace.more_than' : 'flows.pace.less_than', { amount: fmt.money(Math.abs(difference)) })} {t('flows.pace.basis', { count: spending.months })}
        </>
    );
}
