import { useMemo } from 'react';
import { extent } from 'd3-array';
import { scaleLinear } from 'd3-scale';
import { area, curveLinear, curveStepAfter, line } from 'd3-shape';
import { useTranslation } from 'react-i18next';
import { useScrub } from '../../charts/useScrub';
import { useWidth } from '../../charts/useSize';
import type { PortfolioHistory } from '../../types/analysis';
import { historyTicks, intradayTicks, pointPositions, pointTime, sessionSpan } from '../../utils/analysis';
import { monthOf, useFormat } from '../../utils/format';

export type ValueMode = 'value' | 'gain';

const PAD = { top: 22, bottom: 40 };

interface Props {
    history: PortfolioHistory;
    mode: ValueMode;
    index: number | null;
    onIndex: (index: number | null) => void;
    drag: [number, number] | null;
    onDrag: (range: [number, number] | null) => void;
}

/**
 * What the investments are worth next to what was paid for them: the space between the two lines is the gain. Marks at
 * the bottom are the days something was bought. Dragging across reads the gain of a stretch.
 */
export function ValueChart({ history, mode, index, onIndex, drag, onDrag }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [ref, width] = useWidth();
    const height = width < 700 ? 260 : 360;
    const { points } = history;

    const shape = useMemo(() => {
        const xs = pointPositions(history).map(p => p * width);
        const tops = points.map(p => (mode === 'value' ? p.value : (p.gain ?? 0)));
        const bases = points.map(p => (mode === 'value' ? p.invested : 0));
        const [low = 0, high = 1] = extent([...tops, ...bases]);
        const room = (high - low) * 0.04 || 1;
        const y = scaleLinear([low - room, high + room], [height - PAD.bottom, PAD.top]);
        const x = (_: number, i: number) => xs[i];
        const between = (keep: (top: number, base: number) => number) =>
            area<number>(x, (_, i) => y(bases[i]), (v, i) => y(keep(v, bases[i])))(tops) ?? '';
        return {
            xs,
            y,
            tops,
            line: line<number>(x, v => y(v)).curve(curveLinear)(tops) ?? '',
            base: line<number>(x, v => y(v)).curve(curveStepAfter)(bases) ?? '',
            gain: between(Math.max),
            loss: between(Math.min),
        };
    }, [history, points, width, height, mode]);

    const label = (i: number) => (points[i].at ? fmt.time(points[i].at) : fmt.date(points[i].date));
    const scrub = useScrub({
        xs: shape.xs,
        index,
        onIndex,
        onDrag,
        label: t('invest.chartLabel'),
        valueText: i => `${label(i)}: ${fmt.money(points[i].value)}, ${t('invest.paid')} ${fmt.money(points[i].invested)}`,
    });

    const ticks = useMemo(() => {
        const most = Math.max(3, Math.floor(width / 130));
        if (history.interval === 'INTRADAY') {
            const [start, end] = sessionSpan(history);
            return intradayTicks(points.map(pointTime), most).map(ms => ({ x: ((ms - start) / Math.max(1, end - start)) * width, text: fmt.time(ms) }));
        }
        const { ticks: dates, unit } = historyTicks(points.map(p => p.date), most);
        return dates.map(date => ({ x: shape.xs[points.findIndex(p => p.date === date)], text: unit === 'month' ? fmt.monthShort(monthOf(date)) : fmt.dayShort(date) }));
    }, [history, points, shape.xs, width, fmt]);

    const buys = points.flatMap((p, i) => (i > 0 && p.bought > points[i - 1].bought ? [i] : []));
    const at = index ?? null;
    return (
        <div ref={ref} style={{ height }} className="select-none">
            {width > 0 && points.length > 1 && (
                <svg width={width} height={height} className="block cursor-crosshair" {...scrub}>
                    {/* Between the lines: the gain where the value is the higher one, the loss where it is the lower. */}
                    <path d={shape.gain} fill="var(--mark-2)" fillOpacity={0.45} />
                    <path d={shape.loss} fill="var(--out)" fillOpacity={0.45} />
                    {drag && <rect x={shape.xs[drag[0]]} width={shape.xs[drag[1]] - shape.xs[drag[0]]} y={0} height={height} fill="var(--ink)" fillOpacity={0.1} />}
                    <path d={shape.base} fill="none" stroke="var(--ink)" strokeWidth={2} strokeDasharray="1 5" strokeLinecap="round" />
                    <path d={shape.line} fill="none" stroke="var(--mark)" strokeWidth={3} strokeLinejoin="round" />
                    {buys.map(i => (
                        <rect key={i} x={shape.xs[i] - 1.5} width={3} y={height - PAD.bottom + 4} height={8} rx={1.5} fill="var(--mark)" />
                    ))}
                    {ticks.map(tick =>
                        tick.x > 16 && tick.x < width - 28 ? (
                            <text key={`${tick.x}`} x={tick.x} y={height - 9} textAnchor="middle" className="num text-xs font-medium" fill="var(--ink)" fillOpacity={0.75}>
                                {tick.text}
                            </text>
                        ) : null,
                    )}
                    {at != null && points[at] && (
                        <>
                            <line x1={shape.xs[at]} x2={shape.xs[at]} y1={0} y2={height} stroke="var(--ink)" strokeWidth={1.5} />
                            <circle cx={shape.xs[at]} cy={shape.y(shape.tops[at])} r={6} fill="var(--ink)" stroke="var(--stage)" strokeWidth={2} />
                        </>
                    )}
                </svg>
            )}
        </div>
    );
}
