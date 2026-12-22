import { useMemo, useState } from 'react';
import { IconChevronLeft, IconChevronRight } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { PATHS } from '../../app/paths';
import type { CashFlow, NetWorthMonth } from '../../types/reports';
import type { Trade } from '../../types/investments';
import { isYear, shiftPeriod, summarize, type Period } from '../../utils/flows';
import { tone, useFormat } from '../../utils/format';
import { restoredPeriod, storedPeriod } from '../../utils/lastView';
import { RECAP_PARTS, recap, recapMonths, type RecapMonth, type RecapPart } from '../../utils/recap';
import { byYear, monthlyReturns } from '../../utils/returns';
import { readStorage, writeStorage } from '../../utils/storage';
import { IconButton, TextLink } from '../../ui/Button';
import { cx } from '../../ui/cx';
import { Rolling } from '../../ui/Rolling';
import { Section } from '../../ui/Section';
import { Segmented } from '../../ui/Segmented';

const COLORS: Record<RecapPart, string> = { income: 'var(--in)', expense: 'var(--out)', saved: 'var(--cash)', invested: 'var(--invested)', gain: 'var(--up)' };
const TOP_CATEGORIES = 3;
const PERIOD_KEY = 'maney.view.recapPeriod';

interface Props {
    cash: CashFlow;
    trades: Trade[];
    history: NetWorthMonth[];
    /** The current month. */
    month: string;
}

/**
 * A year or a month in five figures, each over the months of its year. Pointing at a month reads it in all five,
 * choosing it stays on it.
 */
export function Recap({ cash, trades, history, month }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [chosen, setChosen] = useState<Period>(() => restoredPeriod(readStorage(PERIOD_KEY), month));
    const [pointed, setPointed] = useState<string | null>(null);
    const setPeriod = (next: Period) => {
        setChosen(next);
        writeStorage(PERIOD_KEY, storedPeriod(next, month));
    };

    const returns = useMemo(() => monthlyReturns(history, trades), [history, trades]);
    const months = useMemo(() => recapMonths(cash, returns), [cash, returns]);
    const years = useMemo(() => byYear(returns, history), [returns, history]);
    const period = pointed ?? chosen;
    const year = period.slice(0, 4);
    const figures = recap(months, period, month);
    const flows = useMemo(() => summarize(cash, period), [cash, period]);
    const first = months[0]?.month ?? month;
    const size = chosen.length;
    const previous = shiftPeriod(chosen, -1);
    const next = shiftPeriod(chosen, 1);
    const rate = isYear(period) ? years.find(y => y.year === period)?.rate : returns.find(r => r.month === period)?.rate;
    const top = flows.destinations.slice(0, TOP_CATEGORIES);

    const detail = (part: RecapPart) => {
        if (part === 'saved') return flows.rate != null && flows.rate > 0 ? t('flows.rate', { rate: fmt.fraction(flows.rate, 0) }) : null;
        if (part === 'gain') return rate == null ? null : t('worth.recap.rate', { rate: fmt.signedFraction(rate) });
        return figures.usual && t(isYear(period) ? 'worth.recap.average' : 'worth.recap.usual', { amount: fmt.money(figures.usual[part]) });
    };

    return (
        <Section
            title={t('worth.recap.title')}
            action={
                <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
                    <div className="flex items-center">
                        <IconButton label={t('flows.previous')} disabled={previous < first.slice(0, size)} onClick={() => setPeriod(previous)}>
                            <IconChevronLeft size={20} />
                        </IconButton>
                        <p aria-live="polite" className="num min-w-32 text-center font-semibold first-letter:uppercase">
                            {isYear(period) ? period : `${fmt.monthName(Number(period.slice(5)))} ${year}`}
                        </p>
                        <IconButton label={t('flows.next')} disabled={next > month.slice(0, size)} onClick={() => setPeriod(next)}>
                            <IconChevronRight size={20} />
                        </IconButton>
                    </div>
                    <Segmented
                        size="sm"
                        label={t('flows.period')}
                        value={isYear(chosen) ? 'year' : 'month'}
                        options={[
                            { value: 'year', label: t('flows.year') },
                            { value: 'month', label: t('flows.month') },
                        ]}
                        onChange={value => setPeriod(value === 'year' ? chosen.slice(0, 4) : month.startsWith(chosen) ? month : `${chosen}-12`)}
                    />
                </div>
            }
        >
            <dl className="grid gap-x-8 md:grid-cols-3 md:gap-y-10 lg:grid-cols-5" onPointerLeave={() => setPointed(null)}>
                {RECAP_PARTS.map(part => {
                    const signed = part === 'gain';
                    return (
                        <div key={part} className="grid grid-cols-[minmax(0,1fr)_7.5rem] items-center gap-x-4 border-b border-line py-4 last:border-0 md:block md:border-0 md:py-0">
                            <div>
                                <dt className="text-[0.9375rem] text-ink-2">{t(`worth.recap.${part}`)}</dt>
                                <dd className={cx('title num mt-0.5 text-[1.5rem] whitespace-nowrap', signed && tone(figures.gain))}>
                                    <Rolling text={signed ? fmt.signedMoney(figures.gain) : fmt.money(figures[part])} />
                                </dd>
                                <dd className="num mt-0.5 min-h-5 text-sm text-ink-2">{detail(part)}</dd>
                            </div>
                            <Bars
                                months={months}
                                year={year}
                                part={part}
                                active={isYear(period) ? null : period}
                                onPoint={setPointed}
                                onChoose={value => {
                                    setPointed(null);
                                    setPeriod(value === chosen ? value.slice(0, 4) : value);
                                }}
                            />
                        </div>
                    );
                })}
            </dl>
            {top.length > 0 && (
                <p className="mt-6 text-[0.9375rem] text-ink-2 md:mt-8">
                    {t('worth.recap.mostly')}{' '}
                    {top.map((item, i) => (
                        <span key={item.id ?? 'none'}>
                            {i > 0 && ', '}
                            <span className="font-medium whitespace-nowrap text-ink">
                                {[item.emoji, item.name ?? t('flows.uncategorized')].filter(Boolean).join(' ')} {fmt.fraction(item.amount / flows.expense, 0)}
                            </span>
                        </span>
                    ))}
                    .{' '}
                    <TextLink to={`${PATHS.flows}?p=${period}`}>{t('worth.recap.more')}</TextLink>
                </p>
            )}
        </Section>
    );
}

interface BarsProps {
    months: readonly RecapMonth[];
    year: string;
    part: RecapPart;
    active: string | null;
    onPoint: (month: string | null) => void;
    onChoose: (month: string) => void;
}

/** The twelve months of the year. For the pointer only: the period's own controls reach every month. */
function Bars({ months, year, part, active, onPoint, onChoose }: BarsProps) {
    // Each figure has its own scale, the same in every year: a year can be compared with another.
    const values = months.map(m => m[part]);
    const high = Math.max(0, ...values);
    const span = high - Math.min(0, ...values) || 1;
    const zero = (high / span) * 100;
    return (
        <div aria-hidden className="relative flex h-12 md:mt-4 md:h-16">
            {Array.from({ length: 12 }, (_, i) => {
                const name = `${year}-${String(i + 1).padStart(2, '0')}`;
                const own = months.find(m => m.month === name);
                const value = own?.[part] ?? 0;
                const height = (Math.abs(value) / span) * 100;
                return (
                    <span
                        key={i}
                        className={cx('relative flex-1', own && 'cursor-pointer')}
                        onPointerEnter={event => event.pointerType === 'mouse' && onPoint(own ? name : null)}
                        onClick={() => own && onChoose(name)}
                    >
                        <span
                            className="absolute inset-x-[12%] rounded-[2px] transition-[height,top,opacity] duration-500 ease-out"
                            style={{
                                top: `${value >= 0 ? zero - height : zero}%`,
                                height: `max(${height}%, 2px)`,
                                background: own ? (part === 'gain' && value < 0 ? 'var(--down)' : COLORS[part]) : 'var(--fill-2)',
                                opacity: active && active !== name ? 0.3 : 1,
                            }}
                        />
                    </span>
                );
            })}
        </div>
    );
}
