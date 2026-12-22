import { useMemo, useState } from 'react';
import { scaleLinear } from 'd3-scale';
import { area, curveMonotoneX, line } from 'd3-shape';
import { useTranslation } from 'react-i18next';
import { useScrub } from '../../charts/useScrub';
import { useWidth } from '../../charts/useSize';
import { usePlan } from '../../data/usePlan';
import type { MonthEnd } from '../../types/reports';
import { MONEY_DECIMALS, addMonths, parseDecimal, useFormat } from '../../utils/format';
import { useAmountsHidden } from '../../utils/hideAmounts';
import { monthsToTarget, project, type MonthlyHabit } from '../../utils/story';
import { unbrokenBefore } from '../../utils/worth';
import { TextField } from '../../ui/Field';
import { Rolling } from '../../ui/Rolling';
import { Slider } from '../../ui/Slider';

const HEIGHT = 320;
const PAD = { top: 26, bottom: 28 };

interface Props {
    month: string;
    /** Month ends so far, this month's too. */
    history: MonthEnd[];
    liquidity: number;
    investments: number;
    habit: MonthlyHabit | null;
}

/**
 * The net worth so far and, from today on, where this pace leads: the liquidity stays as it is, the investments and what
 * is set aside grow at the rate chosen here. Arithmetic on the user's own assumptions, not a forecast.
 */
export function Projection({ month, history, liquidity, investments, habit }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { plan, change: setPlan } = usePlan();
    const hidden = useAmountsHidden();
    const [ref, width] = useWidth();
    const [index, setIndex] = useState<number | null>(null);
    // What is being typed; until then, the saved goal.
    const [typedGoal, setTypedGoal] = useState<string | null>(null);
    const goalText = typedGoal ?? (plan.goal == null ? '' : fmt.toInput(plan.goal));
    const usual = Math.max(0, Math.round(habit?.saved ?? 0));
    const monthly = plan.monthly ?? usual;
    const months = plan.years * 12;
    const rate = plan.rate / 100;

    const { points, flat } = useMemo(
        () => ({
            points: project(investments, monthly, rate, months).map(v => liquidity + v),
            flat: project(investments, monthly, 0, months).map(v => liquidity + v),
        }),
        [investments, liquidity, monthly, rate, months],
    );
    // One line: the month ends before this one, then today and the estimate. `past` is where today is.
    const before = useMemo(() => unbrokenBefore(history, month).map(m => m.total), [history, month]);
    const past = before.length;
    const all = useMemo(() => [...before, ...points], [before, points]);
    const last = all.length - 1;
    const x = scaleLinear([0, last], [0, Math.max(1, width)]);
    const y = scaleLinear([0, Math.max(...all, plan.goal ?? 0, 1)], [HEIGHT - PAD.bottom, PAD.top]);
    const at = Math.min(index ?? last, last);
    const ahead = at - past;
    const monthAt = addMonths(month, ahead);
    const reached = plan.goal == null ? null : monthsToTarget(investments, monthly, rate, plan.goal - liquidity);
    const scrub = useScrub({
        xs: all.map((_, i) => x(i)),
        index,
        onIndex: setIndex,
        label: t('worth.plan.label'),
        valueText: i => `${fmt.month(addMonths(month, i - past))}: ${fmt.money(all[i])}`,
    });
    const years = useMemo(() => {
        const list = all.flatMap((_, i) => (addMonths(month, i - past).endsWith('-01') ? [i] : []));
        const every = Math.max(1, Math.ceil(list.length / Math.max(2, Math.floor(width / 90))));
        return list.filter((_, i) => i % every === 0);
    }, [all, month, past, width]);
    const base = HEIGHT - PAD.bottom;
    const shapeOf = (list: number[], from: number) => area<number>((_, i) => x(from + i), base, y).curve(curveMonotoneX)(list) ?? '';
    const lineOf = (list: number[], from: number) => line<number>((_, i) => x(from + i), y).curve(curveMonotoneX)(list) ?? '';
    const soFar = [...before, points[0]];
    const grows = Math.abs(points[months] - flat[months]) >= 1;
    const sliderMax = Math.max(1000, Math.ceil((usual * 2) / 500) * 500, monthly);

    return (
        <div className="grid gap-8 lg:grid-cols-[1fr_20rem] lg:gap-12">
            <div className="min-w-0">
                <p className="text-sm text-ink-2">{ahead > 0 ? t('worth.plan.in', { month: fmt.month(monthAt) }) : ahead === 0 ? t('worth.plan.now') : fmt.month(monthAt)}</p>
                <p className="display text-4xl">
                    <Rolling text={fmt.money(all[at])} />
                </p>
                <p className="num mt-1.5 min-h-5 text-sm text-ink-2">
                    {ahead > 0 && t(grows ? 'worth.plan.of' : 'worth.plan.ofSaved', { saved: fmt.money(monthly * ahead), growth: fmt.signedMoney(points[ahead] - flat[ahead]) })}
                </p>
                <div ref={ref} className="mt-4" style={{ height: HEIGHT }}>
                    {width > 0 && (
                        <svg width={width} height={HEIGHT} className="block cursor-crosshair overflow-visible" {...scrub}>
                            {/* What happened is solid, what is only estimated is pale and dashed. */}
                            <path d={shapeOf(points, past)} fill="var(--invested)" fillOpacity={0.22} />
                            <path d={shapeOf(soFar, 0)} fill="var(--cash)" fillOpacity={0.9} />
                            {grows && <path d={lineOf(flat, past)} fill="none" stroke="var(--ink-2)" strokeWidth={1.5} strokeDasharray="1 5" strokeLinecap="round" />}
                            <path d={lineOf(points, past)} fill="none" stroke="var(--cash)" strokeWidth={3} strokeDasharray="8 6" />
                            {plan.goal != null && (
                                <g>
                                    <line x1={0} x2={width} y1={y(plan.goal)} y2={y(plan.goal)} stroke="var(--ink)" strokeWidth={1.5} />
                                    <text x={0} y={y(plan.goal) - 6} className="text-xs font-semibold" fill="var(--ink)">
                                        {t('worth.plan.goal')}
                                    </text>
                                </g>
                            )}
                            <line x1={0} x2={width} y1={base} y2={base} stroke="var(--line)" />
                            {years.map(i =>
                                x(i) < width - 16 ? (
                                    <text key={i} x={x(i)} y={HEIGHT - 7} textAnchor={x(i) < 16 ? 'start' : 'middle'} className="num text-xs" fill="var(--ink-2)">
                                        {addMonths(month, i - past).slice(0, 4)}
                                    </text>
                                ) : null,
                            )}
                            <g>
                                <line x1={x(past)} x2={x(past)} y1={y(points[0]) - 26} y2={base} stroke="var(--ink)" strokeWidth={1.5} />
                                <text x={x(past)} y={y(points[0]) - 33} textAnchor="middle" className="text-[0.8125rem] font-semibold" fill="var(--ink)">
                                    {t('worth.plan.now')}
                                </text>
                            </g>
                            {index != null && <line x1={x(at)} x2={x(at)} y1={0} y2={base} stroke="var(--ink)" strokeWidth={1.5} />}
                            <circle cx={x(at)} cy={y(all[at])} r={5.5} fill="var(--cash)" stroke="var(--bg)" strokeWidth={2} />
                        </svg>
                    )}
                </div>
            </div>
            <div className="grid content-start gap-4">
                <Slider label={t('worth.plan.monthly')} text={fmt.money(monthly)} concealed={hidden} value={monthly} min={0} max={sliderMax} step={10} onChange={value => setPlan({ monthly: value })} />
                {plan.monthly != null && plan.monthly !== usual && (
                    <button type="button" className="-mt-3 justify-self-start text-sm font-semibold text-ink-2 underline underline-offset-4 hover:text-ink" onClick={() => setPlan({ monthly: null })}>
                        {t('worth.plan.useUsual', { amount: fmt.money(usual) })}
                    </button>
                )}
                <Slider label={t('worth.plan.rate')} text={fmt.pct(plan.rate)} value={plan.rate} min={-2} max={10} step={0.5} onChange={value => setPlan({ rate: value })} />
                <Slider label={t('worth.plan.horizon')} text={t('worth.plan.years', { count: plan.years })} value={plan.years} min={1} max={30} step={1} onChange={value => setPlan({ years: value })} />
                <TextField
                    label={t('worth.plan.goalLabel')}
                    inputMode="decimal"
                    suffix="€"
                    placeholder={fmt.locale === 'it-IT' ? '100.000' : '100,000'}
                    value={hidden && plan.goal != null ? fmt.money(plan.goal).replace(/\s*€/, '') : goalText}
                    disabled={hidden}
                    onChange={text => {
                        setTypedGoal(text);
                        const { value } = parseDecimal(text, fmt.locale, MONEY_DECIMALS);
                        setPlan({ goal: value != null && value > 0 ? value : null });
                    }}
                    hint={
                        plan.goal == null
                            ? undefined
                            : reached == null
                              ? t('worth.plan.never')
                              : reached === 0
                                ? t('worth.plan.already')
                                : t('worth.plan.reached', { month: fmt.month(addMonths(month, reached)) })
                    }
                />
            </div>
        </div>
    );
}
