import { useState } from 'react';
import { AnimatePresence, motion } from 'motion/react';
import { IconArrowDownRight, IconArrowUpRight } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { Spark } from '../../charts/Spark';
import type { BudgetProgressItem } from '../../types/planning';
import type { CashFlow } from '../../types/reports';
import { isYear, periodIndexes, type FlowItem, type Period } from '../../utils/flows';
import { monthOf, today, useFormat } from '../../utils/format';
import { cx } from '../../ui/cx';

const SHOWN = 8;
const TREND_MONTHS = 12;
/** Changes smaller than this share of the usual amount are "as usual". */
const SAME = 0.1;

interface Props {
    items: FlowItem[];
    total: number;
    cash: CashFlow;
    period: Period;
    budgets: BudgetProgressItem[];
    selected: number | null;
    onSelect: (id: number | null) => void;
}

/** The period's expenses by category: how much, whether more or less than usual, the last year's shape, the budget. */
export function CategoryList({ items, total, cash, period, budgets, selected, onSelect }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [all, setAll] = useState(false);
    const indexes = periodIndexes(cash, period);
    // The shape stops at the last whole month: a month in progress would always look like a fall.
    const now = monthOf(today());
    const end = indexes[indexes.length - 1] ?? cash.months.length - 1;
    const lastIndex = cash.months[end] === now ? end - 1 : end;
    const shown = all ? items : items.slice(0, SHOWN);
    const largest = Math.max(1, ...items.map(i => i.amount));

    return (
        <>
            <ul>
                {shown.map(item => {
                    const open = item.id != null && item.id === selected;
                    const trend = item.category.amounts.slice(Math.max(0, lastIndex + 1 - TREND_MONTHS), lastIndex + 1).map(v => Math.max(0, -v));
                    const budget = isYear(period) ? undefined : budgets.find(b => b.categoryId === item.id && item.id != null);
                    const subs = item.category.subcategories
                        .map(sub => ({ sub, amount: -indexes.reduce((sum, i) => sum + sub.amounts[i], 0) }))
                        .filter(s => Math.abs(s.amount) >= 0.005)
                        .sort((a, b) => b.amount - a.amount);
                    return (
                        <li key={item.id ?? 'none'} className="border-b border-line last:border-0">
                            <button
                                type="button"
                                aria-pressed={open}
                                disabled={item.id == null}
                                onClick={() => onSelect(open ? null : item.id)}
                                className={cx('-mx-3 grid w-[calc(100%+1.5rem)] grid-cols-[2.25rem_1fr_auto] items-center gap-x-3 rounded-2xl px-3 py-3 text-left transition-colors enabled:hover:bg-fill disabled:cursor-default sm:grid-cols-[2.25rem_1fr_auto_7rem]', open && 'bg-fill')}
                            >
                                <span aria-hidden className="grid size-9 place-items-center rounded-full bg-fill text-lg">
                                    {item.emoji ?? '·'}
                                </span>
                                <span className="min-w-0">
                                    <span className="block truncate font-semibold">{item.name ?? t('flows.uncategorized')}</span>
                                    <Versus item={item} />
                                </span>
                                <span className="max-sm:hidden">
                                    <Spark values={trend} color="var(--out)" />
                                </span>
                                <span className="text-right">
                                    <span className="num block font-semibold">{fmt.money(item.amount)}</span>
                                    <span className="num block text-[0.8125rem] text-ink-2">{total > 0 ? fmt.fraction(item.amount / total, 0) : ''}</span>
                                </span>
                                <span aria-hidden className="col-span-full mt-2.5 h-1.5 rounded-full bg-fill-2">
                                    <span
                                        className={cx('block h-full rounded-full', budget?.status === 'OVER' ? 'bg-down' : 'bg-out')}
                                        style={{ width: `${Math.min(1, budget && budget.budget > 0 ? item.amount / budget.budget : item.amount / largest) * 100}%` }}
                                    />
                                </span>
                                {budget && (
                                    <span className={cx('num col-span-full mt-1.5 text-[0.8125rem]', budget.status === 'OVER' ? 'font-semibold text-down' : 'text-ink-2')}>
                                        {budget.remaining >= 0
                                            ? t('flows.budgetLeft', { left: fmt.money(budget.remaining), budget: fmt.money(budget.budget) })
                                            : t('flows.budgetOver', { over: fmt.money(-budget.remaining), budget: fmt.money(budget.budget) })}
                                    </span>
                                )}
                            </button>
                            <AnimatePresence initial={false}>
                                {open && subs.length > 1 && (
                                    <motion.ul initial={{ height: 0, opacity: 0 }} animate={{ height: 'auto', opacity: 1 }} exit={{ height: 0, opacity: 0 }} className="overflow-hidden pl-12">
                                        {subs.map(({ sub, amount }) => (
                                            <li key={sub.categoryId ?? 'own'} className="flex justify-between gap-4 py-1.5 text-sm last:pb-4">
                                                <span>
                                                    {sub.emoji} {sub.name ?? t('flows.ownMovements')}
                                                </span>
                                                <span className="num">{fmt.money(amount)}</span>
                                            </li>
                                        ))}
                                    </motion.ul>
                                )}
                            </AnimatePresence>
                        </li>
                    );
                })}
            </ul>
            {items.length > SHOWN && (
                <button type="button" aria-expanded={all} onClick={() => setAll(!all)} className="mt-3 h-10 text-sm font-semibold underline decoration-ink/25 decoration-2 underline-offset-4 hover:decoration-ink">
                    {all ? t('flows.fewer') : t('flows.allCategories', { count: items.length })}
                </button>
            )}
        </>
    );
}

function Versus({ item }: { item: FlowItem }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    if (item.usual == null) return null;
    const difference = item.amount - item.usual;
    if (item.usual === 0) return <span className="block text-[0.8125rem] text-ink-2">{t('flows.new')}</span>;
    if (Math.abs(difference) < item.usual * SAME) return <span className="block text-[0.8125rem] text-ink-2">{t('flows.asUsual')}</span>;
    const Icon = difference > 0 ? IconArrowUpRight : IconArrowDownRight;
    return (
        <span className="num flex items-center gap-1 text-[0.8125rem] text-ink-2">
            <Icon size={14} className={cx('shrink-0', difference > 0 ? 'text-down' : 'text-up')} />
            {t(difference > 0 ? 'flows.moreBy' : 'flows.lessBy', { amount: fmt.money(Math.abs(difference)) })}
        </span>
    );
}
