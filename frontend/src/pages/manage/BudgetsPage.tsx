import { useState, type ReactNode } from 'react';
import { IconChevronLeft, IconChevronRight, IconPencil, IconPlus, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { budgetsApi } from '../../api/budgets';
import { PATHS } from '../../app/paths';
import { useBudgetProgress, useBudgets, useCashFlow } from '../../data/queries';
import { useAction } from '../../data/useAction';
import { useApiError } from '../../data/useApiError';
import { BudgetForm, type BudgetDraft } from '../../features/manage/BudgetForm';
import { Frame } from '../../features/manage/Frame';
import type { Budget, BudgetProgress, BudgetProgressItem } from '../../types/planning';
import { usualExpense } from '../../utils/flows';
import { addMonths, monthOf, today, useFormat } from '../../utils/format';
import { budgetBar, showsProjection } from '../../utils/planning';
import { Button, IconButton, TextLink } from '../../ui/Button';
import { confirm } from '../../ui/confirm';
import { cx } from '../../ui/cx';
import { Menu } from '../../ui/Menu';
import { Section } from '../../ui/Section';
import { Sheet } from '../../ui/Sheet';
import { Empty, LoadError, LoadingRows } from '../../ui/States';

/** Categories without a limit offered with what is usually spent on them. */
const SUGGESTED = 5;
/** Round figures are easier to keep in mind: suggestions go up to the next ten. */
const roundUp = (value: number) => Math.ceil(value / 10) * 10;

type Open = { budget?: Budget; draft?: BudgetDraft };

export function BudgetsPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const showError = useApiError();
    const action = useAction();
    const [now] = useState(() => monthOf(today()));
    const [month, setMonth] = useState(now);
    const [open, setOpen] = useState<Open | null>(null);
    const progress = useBudgetProgress(month);
    const { data: budgets } = useBudgets();
    const { data: cash } = useCashFlow();
    const items = progress.data?.budgets ?? [];

    // What is usual is the average of up to twelve months before this one, as on the money page.
    const covered = new Set((budgets ?? []).filter(b => !b.toMonth || b.toMonth >= now).map(b => b.categoryId));
    const suggestions = (budgets && cash ? cash.categories : [])
        .filter(category => category.kind === 'EXPENSE')
        .map(category => ({ id: category.categoryId, name: category.name, emoji: category.emoji, usual: usualExpense(category.amounts, cash?.months ?? [], now) }))
        .filter(item => item.id != null && !covered.has(item.id) && item.usual >= 10)
        .sort((a, b) => b.usual - a.usual)
        .slice(0, SUGGESTED);

    const remove = async (budget: Budget) => {
        const name = budget.categoryId == null ? t('budgets.total') : (budget.categoryName ?? '');
        if (await confirm({ title: t('budgets.deleteTitle'), message: t('budgets.deleteConfirm', { name }), action: t('common.delete'), danger: true })) {
            await action.run(() => budgetsApi.delete(budget.id), t('budgets.deleted'));
        }
    };

    return (
        <Frame
            place="budgets"
            note={progress.data && month === now ? t('budgets.dayOf', { elapsed: progress.data.elapsedDays, days: progress.data.daysInMonth }) : undefined}
            action={
                <Button variant="solid" onClick={() => setOpen({})}>
                    <IconPlus size={18} />
                    {t('budgets.add')}
                </Button>
            }
        >
            <div className="mb-6 flex items-center gap-1">
                <IconButton label={t('budgets.prevMonth')} className="-ml-2.5" onClick={() => setMonth(addMonths(month, -1))}>
                    <IconChevronLeft size={20} />
                </IconButton>
                <h2 className="title min-w-40 text-center text-xl first-letter:uppercase">
                    {fmt.monthName(Number(month.slice(5)))} {month.slice(0, 4)}
                </h2>
                <IconButton label={t('budgets.nextMonth')} onClick={() => setMonth(addMonths(month, 1))}>
                    <IconChevronRight size={20} />
                </IconButton>
                {month !== now && (
                    <Button size="sm" className="ml-2" onClick={() => setMonth(now)}>
                        {t('budgets.thisMonth')}
                    </Button>
                )}
            </div>
            <div className="grid gap-14">
                {progress.error && !progress.data ? (
                    <LoadError message={showError(progress.error) ?? ''} onRetry={() => void progress.refetch()} />
                ) : !progress.data ? (
                    <LoadingRows />
                ) : items.length === 0 ? (
                    <Empty title={t('budgets.empty')}>{t('budgets.emptyHint')}</Empty>
                ) : (
                    <ul className="grid gap-9">
                        {items.map(item => {
                            const budget = budgets?.find(b => b.id === item.budgetId);
                            return (
                                <Meter
                                    key={item.budgetId}
                                    item={item}
                                    progress={progress.data}
                                    menu={
                                        budget && (
                                            <Menu
                                                label={t('budgets.actionsFor', { name: item.name ?? t('budgets.total') })}
                                                actions={[
                                                    { label: t('common.edit'), icon: <IconPencil size={17} />, onClick: () => setOpen({ budget }) },
                                                    { label: t('common.delete'), icon: <IconTrash size={17} />, danger: true, onClick: () => void remove(budget) },
                                                ]}
                                            />
                                        )
                                    }
                                />
                            );
                        })}
                    </ul>
                )}
                {suggestions.length > 0 && (
                    <Section title={t('manage.budgets.without')} note={t('manage.budgets.withoutNote')}>
                        <ul>
                            {suggestions.map(item => (
                                <li key={item.id} className="flex items-center gap-3 border-b border-line py-2.5 last:border-0">
                                    <span aria-hidden className="grid size-10 place-items-center rounded-full bg-fill text-lg">
                                        {item.emoji ?? '·'}
                                    </span>
                                    <span className="min-w-0 flex-1">
                                        <span className="block truncate font-semibold">{item.name}</span>
                                        <span className="num block text-sm text-ink-2">{t('manage.budgets.usual', { amount: fmt.money(item.usual) })}</span>
                                    </span>
                                    <Button size="sm" onClick={() => setOpen({ draft: { categoryId: item.id, amount: roundUp(item.usual) } })}>
                                        {t('manage.budgets.set')}
                                    </Button>
                                </li>
                            ))}
                        </ul>
                    </Section>
                )}
            </div>
            <Sheet open={open !== null} onClose={() => setOpen(null)} title={t(open?.budget ? 'budgets.edit' : 'budgets.add')}>
                {open && <BudgetForm budget={open.budget} draft={open.draft} month={month} onDone={() => setOpen(null)} />}
            </Sheet>
        </Frame>
    );
}

/** Spent against the limit; the thin mark is where this pace would end the month. */
function Meter({ item, progress, menu }: { item: BudgetProgressItem; progress: BudgetProgress; menu: ReactNode }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const projecting = showsProjection(progress.elapsedDays, progress.daysInMonth);
    const bar = budgetBar(item, projecting);
    const over = item.remaining < 0;
    const name = item.name ?? t('budgets.total');
    return (
        <li>
            <div className="flex items-center gap-3">
                {item.emoji && (
                    <span aria-hidden className="text-2xl">
                        {item.emoji}
                    </span>
                )}
                <div className="min-w-0 flex-1">
                    {item.categoryId == null ? (
                        <p className="title text-xl">{name}</p>
                    ) : (
                        <TextLink to={`${PATHS.flows}?p=${progress.month}&category=${item.categoryId}`} className="title text-xl">
                            {name}
                        </TextLink>
                    )}
                </div>
                <p className={cx('shrink-0 text-right leading-tight', over && 'text-down')}>
                    <span className="block text-sm text-ink-2">{t(over ? 'manage.budgets.beyond' : 'manage.budgets.left')}</span>
                    <span className="num text-lg font-semibold">{fmt.money(Math.abs(item.remaining))}</span>
                </p>
                {menu}
            </div>
            <div aria-hidden className="relative mt-3 h-4 rounded-full bg-fill-2">
                <span className={cx('block h-full rounded-full', over ? 'bg-down' : 'bg-out')} style={{ width: `${bar.spent}%` }} />
                {bar.limit != null && <span className="absolute -inset-y-1 w-[3px] -translate-x-1/2 rounded-full bg-ink outline-2 outline-bg" style={{ left: `${bar.limit}%` }} />}
                {bar.projected != null && bar.projected > bar.spent && <span className="absolute inset-y-0 w-0.5 bg-ink/60" style={{ left: `calc(${bar.projected}% - 1px)` }} />}
            </div>
            <p className="num mt-2 text-sm text-ink-2">
                {[
                    t('budgets.spentOf', { spent: fmt.money(item.spent), budget: fmt.money(item.budget) }),
                    projecting ? t('budgets.projected', { amount: fmt.money(item.projected) }) : null,
                    item.carriedOver > 0 ? t('budgets.carried', { amount: fmt.money(item.carriedOver) }) : item.carriedOver < 0 ? t('budgets.carriedNegative', { amount: fmt.money(-item.carriedOver) }) : null,
                ]
                    .filter(Boolean)
                    .join(' · ')}
            </p>
        </li>
    );
}
