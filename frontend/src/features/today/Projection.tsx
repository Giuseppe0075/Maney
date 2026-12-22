import { useMemo, useState } from 'react';
import { scaleLinear } from 'd3-scale';
import { area, curveMonotoneX, line } from 'd3-shape';
import { useTranslation } from 'react-i18next';
import { useScrub } from '../../charts/useScrub';
import { useWidth } from '../../charts/useSize';
import { MONEY_DECIMALS, addMonths, parseDecimal, useFormat } from '../../utils/format';
import { setPlan, usePlan } from '../../utils/plan';
import { monthsToTarget, project, type MonthlyHabit } from '../../utils/story';
import { TextField } from '../../ui/Field';
import { Rolling } from '../../ui/Rolling';
import { Slider } from '../../ui/Slider';

const HEIGHT = 240;
const PAD = { top: 16, bottom: 26 };

interface Props {
    month: string;
    liquidity: number;
    investments: number;
    habit: MonthlyHabit | null;
}

/**
 * Where today's pace leads: the liquidity stays as it is, the investments and what is set aside grow at the rate chosen
 * here. Arithmetic on the user's own assumptions, not a forecast.
 */
export function Projection({ month, liquidity, investments, habit }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const plan = usePlan();
    const [ref, width] = useWidth();
    const [index, setIndex] = useState<number | null>(null);
    const [goalText, setGoalText] = useState(() => (plan.goal == null ? '' : fmt.toInput(plan.goal)));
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
    const x = scaleLinear([0, months], [0, Math.max(1, width)]);
    const y = scaleLinear([0, Math.max(...points, plan.goal ?? 0, 1)], [HEIGHT - PAD.bottom, PAD.top]);
    const at = index ?? months;
    const monthAt = addMonths(month, at);
    const reached = plan.goal == null ? null : monthsToTarget(investments, monthly, rate, plan.goal - liquidity);
    const scrub = useScrub({
        xs: points.map((_, i) => x(i)),
        index,
        onIndex: setIndex,
        label: t('today.plan.label'),
        valueText: i => `${fmt.month(addMonths(month, i))}: ${fmt.money(points[i])}`,
    });
    const sliderMax = Math.max(1000, Math.ceil((usual * 2) / 500) * 500, monthly);

    return (
        <div className="grid gap-8 lg:grid-cols-[1fr_20rem] lg:gap-12">
            <div className="min-w-0">
                <p className="text-sm text-ink-2">{t('today.plan.in', { month: fmt.month(monthAt) })}</p>
                <p className="display text-4xl">
                    <Rolling text={fmt.money(points[at])} />
                </p>
                <p className="num mt-1.5 text-sm text-ink-2">
                    {t('today.plan.of', { saved: fmt.money(monthly * at), growth: fmt.signedMoney(points[at] - flat[at]) })}
                </p>
                <div ref={ref} className="mt-4" style={{ height: HEIGHT }}>
                    {width > 0 && (
                        <svg width={width} height={HEIGHT} className="block cursor-crosshair overflow-visible" {...scrub}>
                            <path d={area<number>((_, i) => x(i), HEIGHT - PAD.bottom, y).curve(curveMonotoneX)(points) ?? ''} fill="var(--invested)" fillOpacity={0.35} />
                            <path d={line<number>((_, i) => x(i), y).curve(curveMonotoneX)(flat) ?? ''} fill="none" stroke="var(--cash)" strokeWidth={2} strokeDasharray="2 5" strokeLinecap="round" />
                            <path d={line<number>((_, i) => x(i), y).curve(curveMonotoneX)(points) ?? ''} fill="none" stroke="var(--cash)" strokeWidth={3} />
                            {plan.goal != null && (
                                <g>
                                    <line x1={0} x2={width} y1={y(plan.goal)} y2={y(plan.goal)} stroke="var(--ink)" strokeWidth={1.5} />
                                    <text x={0} y={y(plan.goal) - 6} className="text-xs font-semibold" fill="var(--ink)">
                                        {t('today.plan.goal')}
                                    </text>
                                </g>
                            )}
                            <line x1={0} x2={width} y1={HEIGHT - PAD.bottom} y2={HEIGHT - PAD.bottom} stroke="var(--line)" />
                            {Array.from({ length: plan.years + 1 }, (_, i) => i)
                                .filter(i => plan.years <= 6 || i % Math.ceil(plan.years / 6) === 0)
                                .map(i => (
                                    <text key={i} x={x(i * 12)} y={HEIGHT - 6} textAnchor={i === 0 ? 'start' : i === plan.years ? 'end' : 'middle'} className="num text-xs" fill="var(--ink-2)">
                                        {addMonths(month, i * 12).slice(0, 4)}
                                    </text>
                                ))}
                            {index != null && <line x1={x(index)} x2={x(index)} y1={0} y2={HEIGHT - PAD.bottom} stroke="var(--ink)" strokeWidth={1.5} />}
                            <circle cx={x(at)} cy={y(points[at])} r={5.5} fill="var(--cash)" stroke="var(--bg)" strokeWidth={2} />
                        </svg>
                    )}
                </div>
            </div>
            <div className="grid content-start gap-4">
                <Slider label={t('today.plan.monthly')} text={fmt.money(monthly)} value={monthly} min={0} max={sliderMax} step={10} onChange={value => setPlan({ monthly: value })} />
                {plan.monthly != null && plan.monthly !== usual && (
                    <button type="button" className="-mt-3 justify-self-start text-sm font-semibold text-ink-2 underline underline-offset-4 hover:text-ink" onClick={() => setPlan({ monthly: null })}>
                        {t('today.plan.useUsual', { amount: fmt.money(usual) })}
                    </button>
                )}
                <Slider label={t('today.plan.rate')} text={fmt.pct(plan.rate)} value={plan.rate} min={-2} max={10} step={0.5} onChange={value => setPlan({ rate: value })} />
                <Slider label={t('today.plan.horizon')} text={t('today.plan.years', { count: plan.years })} value={plan.years} min={1} max={30} step={1} onChange={value => setPlan({ years: value })} />
                <TextField
                    label={t('today.plan.goalLabel')}
                    inputMode="decimal"
                    suffix="€"
                    placeholder={fmt.locale === 'it-IT' ? '100.000' : '100,000'}
                    value={goalText}
                    onChange={text => {
                        setGoalText(text);
                        const { value } = parseDecimal(text, fmt.locale, MONEY_DECIMALS);
                        setPlan({ goal: value != null && value > 0 ? value : null });
                    }}
                    hint={
                        plan.goal == null
                            ? undefined
                            : reached == null
                              ? t('today.plan.never')
                              : reached === 0
                                ? t('today.plan.already')
                                : t('today.plan.reached', { month: fmt.month(addMonths(month, reached)) })
                    }
                />
            </div>
        </div>
    );
}
