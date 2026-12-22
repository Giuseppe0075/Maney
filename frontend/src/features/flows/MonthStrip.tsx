import { useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import type { CashFlow } from '../../types/reports';
import type { Period } from '../../utils/flows';
import { useFormat } from '../../utils/format';
import { cx } from '../../ui/cx';
import { useRoving } from '../../ui/roving';

const BAR = 64;

interface Props {
    cash: CashFlow;
    period: Period;
    onPeriod: (period: Period) => void;
}

/** Every month since the first, income beside expenses: the overview and, at the same time, the way to move in time. */
export function MonthStrip({ cash, period, onPeriod }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const scroller = useRef<HTMLDivElement>(null);
    const top = Math.max(1, ...cash.totals.income, ...cash.totals.expense.map(Math.abs));
    const years = [...new Set(cash.months.map(m => m.slice(0, 4)))];

    const inStrip = (key: string) => cash.months.includes(key) || years.includes(key);
    const roving = useRoving(inStrip(period) ? period : cash.months.at(-1), inStrip);

    // Keeps the chosen period in view, scrolling only the strip itself.
    useEffect(() => {
        const box = scroller.current;
        const chosen = box?.querySelectorAll<HTMLElement>('[data-chosen]');
        if (!box || !chosen?.length) return;
        const left = chosen[0].offsetLeft;
        const right = chosen[chosen.length - 1].offsetLeft + chosen[chosen.length - 1].offsetWidth;
        box.scrollTo({ left: (left + right) / 2 - box.clientWidth / 2 });
    }, [period, cash.months.length]);

    return (
        <div ref={scroller} className="overflow-x-auto [scrollbar-width:none]" role="group" {...roving.group} aria-label={t('flows.strip')}>
            <div className="flex w-max gap-5 px-[max(1.125rem,calc((100vw-80rem)/2+2.5rem))]">
                {years.map(year => (
                    <div key={year}>
                        <div className="flex">
                            {cash.months.map((month, i) => {
                                if (!month.startsWith(year)) return null;
                                const chosen = month.startsWith(period);
                                const income = cash.totals.income[i];
                                const expense = -cash.totals.expense[i];
                                return (
                                    <button
                                        key={month}
                                        type="button"
                                        {...roving.item(month)}
                                        data-chosen={chosen || undefined}
                                        aria-pressed={month === period}
                                        aria-label={`${fmt.month(month)}: ${t('flows.income')} ${fmt.money(income)}, ${t('flows.expense')} ${fmt.money(expense)}`}
                                        title={`${fmt.month(month)}\n${t('flows.income')} ${fmt.money(income)}\n${t('flows.expense')} ${fmt.money(expense)}`}
                                        onClick={() => onPeriod(month === period ? year : month)}
                                        className={cx('group flex w-[1.875rem] flex-col items-center gap-1 rounded-lg pt-2 pb-1 transition-colors', month === period ? 'bg-ink/10' : 'hover:bg-ink/8', !chosen && 'opacity-45 hover:opacity-100')}
                                    >
                                        <span aria-hidden className="flex items-end gap-0.5" style={{ height: BAR }}>
                                            <span className="w-2 rounded-t-[3px] bg-in" style={{ height: `${Math.max(0, income / top) * 100}%` }} />
                                            <span className="w-2 rounded-t-[3px] bg-out" style={{ height: `${Math.max(0, expense / top) * 100}%` }} />
                                        </span>
                                        <span aria-hidden className="narrow text-[0.6875rem] font-semibold">
                                            {fmt.monthName(Number(month.slice(5))).slice(0, 1).toUpperCase()}
                                        </span>
                                    </button>
                                );
                            })}
                        </div>
                        <button
                            type="button"
                            {...roving.item(year)}
                            aria-pressed={period === year}
                            onClick={() => onPeriod(year)}
                            className={cx('num mt-1 h-8 w-full border-t-2 text-left text-sm font-semibold transition-colors', period === year ? 'border-ink' : 'border-ink/20 hover:border-ink/50')}
                        >
                            {year}
                        </button>
                    </div>
                ))}
            </div>
        </div>
    );
}
