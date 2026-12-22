import { useMemo } from 'react';
import { extent } from 'd3-array';
import { scaleLinear } from 'd3-scale';
import { area, curveLinear, curveStepAfter, line } from 'd3-shape';
import { useTranslation } from 'react-i18next';
import { Glow, Knob } from '../../charts/Glow';
import { endMargin } from '../../charts/endMargin';
import { useScrub } from '../../charts/useScrub';
import { useWidth } from '../../charts/useSize';
import type { PortfolioHistory } from '../../types/analysis';
import { historyTicks, intradayTicks, pointPositions, pointTime, sessionSpan } from '../../utils/analysis';
import { monthOf, useFormat } from '../../utils/format';

export type ValueMode = 'value' | 'gain';

const PAD = { top: 26, bottom: 44 };

interface Props {
    history: PortfolioHistory;
    mode: ValueMode;
    index: number | null;
    onIndex: (index: number | null) => void;
    drag: [number, number] | null;
    onDrag: (range: [number, number] | null) => void;
}

/**
 * What the investments are worth, in ink over its light, and what was paid for them, dotted: the space between the two
 * lines is the gain. The dots at the bottom are the days something was bought. Dragging across reads the gain of a stretch.
 */
export function ValueChart({ history, mode, index, onIndex, drag, onDrag }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [ref, width] = useWidth();
    const height = width < 700 ? 280 : 380;
    const { points } = history;

    // The line ends at the page's margin; its light goes on to the edge.
    const plot = width - endMargin(width);

    const shape = useMemo(() => {
        const xs = pointPositions(history).map(p => p * plot);
        const tops = points.map(p => (mode === 'value' ? p.value : (p.gain ?? 0)));
        const bases = points.map(p => (mode === 'value' ? p.invested : 0));
        const [low = 0, high = 1] = extent([...tops, ...bases]);
        const room = (high - low) * 0.04 || 1;
        const y = scaleLinear([low - room, high + room], [height - PAD.bottom, PAD.top]);
        const x = (_: number, i: number) => xs[i];
        return {
            xs,
            y,
            tops,
            line: line<number>(x, v => y(v)).curve(curveLinear)(tops) ?? '',
            base: line<number>(x, v => y(v)).curve(curveStepAfter)(bases) ?? '',
            area: area<number>(x, height - PAD.bottom, v => y(v))(tops) ?? '',
        };
    }, [history, points, plot, height, mode]);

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
            return intradayTicks(points.map(pointTime), most).map(ms => ({ x: ((ms - start) / Math.max(1, end - start)) * plot, text: fmt.time(ms) }));
        }
        const { ticks: dates, unit } = historyTicks(points.map(p => p.date), most);
        return dates.map(date => ({ x: shape.xs[points.findIndex(p => p.date === date)], text: unit === 'month' ? fmt.monthShort(monthOf(date)) : fmt.dayShort(date) }));
    }, [history, points, shape.xs, plot, width, fmt]);

    const buys = points.flatMap((p, i) => (i > 0 && p.bought > points[i - 1].bought ? [i] : []));
    const last = points.length - 1;
    const at = index != null && points[index] ? index : last;
    const reading = at !== last || index != null;
    return (
        <div ref={ref} style={{ height }} className="select-none">
            {width > 0 && points.length > 1 && (
                <svg width={width} height={height} className="block cursor-crosshair" {...scrub}>
                    <Glow area={shape.area} end={{ x: shape.xs[last], y: shape.y(shape.tops[last]) }} reach={Math.min(90, width - shape.xs[last])} height={height - PAD.bottom} />
                    <path d={shape.base} fill="none" stroke="var(--ink-2)" strokeWidth={2} strokeDasharray="2 6" strokeLinecap="round" />
                    <path d={shape.line} fill="none" stroke="var(--ink)" strokeWidth={3} strokeLinejoin="round" strokeLinecap="round" />
                    {/* What comes after the point being read steps back. */}
                    <rect x={shape.xs[at]} width={width - shape.xs[at]} height={height - PAD.bottom} fill="var(--stage)" className="transition-opacity" opacity={reading && !drag ? 0.72 : 0} />
                    {drag && (
                        <g>
                            <rect x={shape.xs[drag[0]]} width={shape.xs[drag[1]] - shape.xs[drag[0]]} height={height - PAD.bottom} fill="var(--ink)" fillOpacity={0.1} />
                            {drag.map(i => (
                                <line key={i} x1={shape.xs[i]} x2={shape.xs[i]} y1={0} y2={height - PAD.bottom} stroke="var(--ink)" strokeWidth={2} />
                            ))}
                        </g>
                    )}
                    {buys.map(i => (
                        <circle key={i} cx={shape.xs[i]} cy={height - PAD.bottom + 7} r={2.5} fill="var(--sun-text)" />
                    ))}
                    {ticks.map(tick =>
                        tick.x > 16 && tick.x < width - 28 ? (
                            <text key={`${tick.x}`} x={tick.x} y={height - 7} textAnchor="middle" className="num text-[0.8125rem]" fill="var(--ink-2)">
                                {tick.text}
                            </text>
                        ) : null,
                    )}
                    <line x1={shape.xs[at]} x2={shape.xs[at]} y1={shape.y(shape.tops[at])} y2={height - PAD.bottom} stroke="var(--ink)" strokeWidth={2} className="transition-opacity" opacity={reading ? 0.45 : 0} />
                    <Knob x={shape.xs[at]} y={shape.y(shape.tops[at])} reading={reading} />
                </svg>
            )}
        </div>
    );
}
