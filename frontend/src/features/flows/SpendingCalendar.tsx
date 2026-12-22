import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { addDays, dayOfMonth, useFormat } from '../../utils/format';
import { isYear, periodRange, type Period } from '../../utils/flows';
import { cx } from '../../ui/cx';
import { useRoving } from '../../ui/roving';

/** Shares of the expense colour mixed into the surface, from the smallest days to the largest. */
const STEPS = [18, 38, 60, 82, 100];

interface Props {
    period: Period;
    spent: Map<string, number>;
    today: string;
    day: string | null;
    onDay: (day: string | null) => void;
}

/** Spending day by day: a month as a calendar, a year as twelve rows of days. Pick a day to see its movements. */
export function SpendingCalendar({ period, spent, today, day, onDay }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [hover, setHover] = useState<string | null>(null);
    const year = isYear(period);
    const { from, to } = periodRange(period);

    const shown = (iso: string) => iso.startsWith(period) && iso <= today;
    const roving = useRoving(day && shown(day) ? day : shown(today) ? today : from, shown);

    // Five groups of days of about the same size: one rent day must not make every other day look like nothing.
    const limits = useMemo(() => {
        const values = [...spent.entries()].filter(([d]) => d.startsWith(period)).map(([, v]) => v).sort((a, b) => a - b);
        return STEPS.slice(0, -1).map((_, i) => values[Math.floor(((i + 1) / STEPS.length) * values.length)] ?? Infinity);
    }, [spent, period]);
    const fill = (value: number) => {
        if (value <= 0) return undefined;
        const step = limits.findIndex(limit => value < limit);
        return `color-mix(in oklab, var(--out) ${STEPS[step < 0 ? STEPS.length - 1 : step]}%, var(--fill))`;
    };

    const cell = (iso: string, className: string, label?: string) => {
        const value = spent.get(iso) ?? 0;
        const future = iso > today;
        const step = value > 0 ? limits.findIndex(limit => value < limit) : 0;
        return (
            <button
                key={iso}
                type="button"
                {...roving.item(iso)}
                disabled={future}
                aria-pressed={day === iso}
                aria-label={`${fmt.dayShort(iso)}: ${fmt.money(value)}`}
                onClick={() => onDay(day === iso ? null : iso)}
                onPointerEnter={() => setHover(iso)}
                onPointerLeave={() => setHover(null)}
                onFocus={() => setHover(iso)}
                onBlur={() => setHover(null)}
                className={cx(className, 'num transition-[scale] enabled:hover:scale-110', future ? 'opacity-35' : value === 0 && 'bg-fill', day === iso && 'outline-2 outline-offset-1 outline-ink', value > 0 && (step < 0 || step >= 2) && 'text-bg')}
                style={{ background: fill(value) }}
            >
                {label}
            </button>
        );
    };

    const read = hover ?? day;
    return (
        <div role="group" aria-label={t('flows.calendar')} {...roving.group}>
            <p className="num mb-3 h-6 text-[0.9375rem]" aria-hidden>
                {read ? (
                    <>
                        <span className="text-ink-2">{fmt.weekdayDayMonth(read)}</span> <b className="font-semibold">{fmt.money(spent.get(read) ?? 0)}</b>
                    </>
                ) : (
                    <span className="text-ink-2">{t('flows.calendarHint')}</span>
                )}
            </p>
            {year ? (
                <div className="grid gap-[3px]">
                    {Array.from({ length: 12 }, (_, m) => {
                        const month = `${period}-${String(m + 1).padStart(2, '0')}`;
                        const last = Number(periodRange(month).to.slice(8));
                        return (
                            <div key={month} className="grid grid-cols-[1.75rem_repeat(31,minmax(0,1fr))] items-center gap-[2px] sm:gap-[3px]">
                                <span className="narrow text-xs text-ink-2">{fmt.monthName(m + 1).slice(0, 3)}</span>
                                {Array.from({ length: last }, (_, d) => cell(dayOfMonth(month, d + 1), 'aspect-square rounded-[3px] sm:rounded-[4px]'))}
                            </div>
                        );
                    })}
                </div>
            ) : (
                <div className="grid max-w-md grid-cols-7 gap-1.5">
                    {Array.from({ length: 7 }, (_, i) => (
                        <span key={i} aria-hidden className="pb-1 text-center text-xs text-ink-2">
                            {fmt.weekday(i + 1).slice(0, 3)}
                        </span>
                    ))}
                    {Array.from({ length: (new Date(`${from}T00:00:00`).getDay() + 6) % 7 }, (_, i) => (
                        <span key={`e${i}`} />
                    ))}
                    {Array.from({ length: Number(to.slice(8)) }, (_, i) => addDays(from, i)).map(iso => cell(iso, 'grid h-11 place-items-center rounded-xl text-sm font-medium', String(Number(iso.slice(8)))))}
                </div>
            )}
        </div>
    );
}
