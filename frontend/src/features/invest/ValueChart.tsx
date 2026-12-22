import { useEffect, useMemo, useRef } from 'react';
import { extent } from 'd3-array';
import { scaleLinear } from 'd3-scale';
import { area, curveLinear, curveStepAfter, line } from 'd3-shape';
import { useReducedMotion } from 'motion/react';
import { useTranslation } from 'react-i18next';
import { useScrub } from '../../charts/useScrub';
import { useWidth } from '../../charts/useSize';
import type { PortfolioHistory } from '../../types/analysis';
import { historyTicks, intradayTicks, pointLabel, pointPositions, pointsByDay, pointTime, sessionSpan } from '../../utils/analysis';
import { monthOf, useFormat } from '../../utils/format';
import { SAMPLES, mix, resample, settle } from '../../utils/morph';

export type ValueMode = 'value' | 'gain';

const PAD = { top: 22, bottom: 40 };
const MORPH_MS = 760;

/** The two lines as heights (0 at the bottom, 1 at the top) at each sample, and where the last point stands (0…1). */
interface Shape {
    top: number[];
    base: number[];
    end: number;
}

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
 * the bottom are the days something was bought. Dragging across reads the gain of a stretch. With another range the lines
 * flow from the old shape to the new one.
 */
export function ValueChart({ history, mode, index, onIndex, drag, onDrag }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [ref, width] = useWidth();
    const height = width < 700 ? 260 : 360;
    const { points } = history;

    /** The heights alone, so a new width doesn't count as a new shape. */
    const target = useMemo(() => {
        const positions = pointPositions(history);
        const tops = points.map(p => (mode === 'value' ? p.value : (p.gain ?? 0)));
        const bases = points.map(p => (mode === 'value' ? p.invested : 0));
        const [low = 0, high = 1] = extent([...tops, ...bases]);
        const room = (high - low) * 0.04 || 1;
        const scale = scaleLinear([low - room, high + room], [0, 1]);
        const up = (values: number[]) => values.map(v => scale(v));
        const shape: Shape = { top: resample(positions, up(tops)), base: resample(positions, up(bases), true), end: positions[positions.length - 1] ?? 1 };
        return { positions, tops, bases, scale, shape };
    }, [history, points, mode]);

    const shape = useMemo(() => {
        const { positions, tops, bases, scale } = target;
        const xs = positions.map(p => p * width);
        const height01 = scaleLinear([0, 1], [height - PAD.bottom, PAD.top]);
        const y = (value: number) => height01(scale(value));
        const x = (_: number, i: number) => xs[i];
        const between = (keep: (top: number, base: number) => number) =>
            area<number>(x, (_, i) => y(bases[i]), (v, i) => y(keep(v, bases[i])))(tops) ?? '';
        return {
            xs,
            y,
            tops,
            paths: {
                line: line<number>(x, v => y(v)).curve(curveLinear)(tops) ?? '',
                base: line<number>(x, v => y(v)).curve(curveStepAfter)(bases) ?? '',
                gain: between(Math.max),
                loss: between(Math.min),
            },
        };
    }, [target, width, height]);

    const reduced = useReducedMotion();
    const lineRef = useRef<SVGPathElement>(null);
    const baseRef = useRef<SVGPathElement>(null);
    const gainRef = useRef<SVGPathElement>(null);
    const lossRef = useRef<SVGPathElement>(null);
    /** What is on screen, and the shape it has finished moving to. */
    const drawn = useRef<Shape | null>(null);
    const settled = useRef<Shape | null>(null);

    // Drawn outside React's render: a move changes the paths every frame.
    useEffect(() => {
        if (width === 0 || target.shape.top.length === 0) return;
        const draw = (paths: Record<'line' | 'base' | 'gain' | 'loss', string>) => {
            lineRef.current?.setAttribute('d', paths.line);
            baseRef.current?.setAttribute('d', paths.base);
            gainRef.current?.setAttribute('d', paths.gain);
            lossRef.current?.setAttribute('d', paths.loss);
        };
        const finish = () => {
            drawn.current = settled.current = target.shape;
            draw(shape.paths);
        };
        if (reduced || settled.current === target.shape) return finish();
        // From what is on screen; the first time, up from the ground.
        const from = drawn.current ?? { top: target.shape.top.map(() => 0), base: target.shape.base.map(() => 0), end: target.shape.end };
        let frame = 0;
        let start: number | null = null;
        const step = (now: number) => {
            start ??= now;
            const p = Math.min(1, (now - start) / MORPH_MS);
            if (p === 1) return finish();
            const eased = settle(p);
            const current: Shape = {
                top: mix(from.top, target.shape.top, eased),
                base: mix(from.base, target.shape.base, eased),
                end: target.shape.end,
            };
            drawn.current = current;
            draw(sampledPaths(current, width, height));
            frame = requestAnimationFrame(step);
        };
        frame = requestAnimationFrame(step);
        return () => cancelAnimationFrame(frame);
    }, [target, shape, width, height, reduced]);

    const label = (i: number) => pointLabel(history, points[i], fmt);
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
        const days = pointsByDay(points);
        const { ticks: dates, unit } = historyTicks(days.map(day => day.date), most);
        const ends = new Map(days.map(({ date, first, count }) => [date, { from: shape.xs[Math.max(0, first - 1)], to: shape.xs[first + count - 1] }]));
        // With points within the days, a day is a stretch and its name goes under the middle.
        const detailed = days.length < points.length;
        const under = (date: string) => {
            const { from, to } = ends.get(date)!;
            return detailed ? (from + to) / 2 : to;
        };
        return dates.map(date => ({ x: under(date), text: unit === 'month' ? fmt.monthShort(monthOf(date)) : fmt.dayShort(date) }));
    }, [history, points, shape.xs, width, fmt]);

    const buys = points.flatMap((p, i) => (i > 0 && p.bought > points[i - 1].bought ? [i] : []));
    const at = index ?? null;
    return (
        <div ref={ref} style={{ height }} className="select-none">
            {width > 0 && points.length > 1 && (
                <svg width={width} height={height} className="block cursor-crosshair" {...scrub}>
                    {/* Between the lines: the gain where the value is the higher one, the loss where it is the lower. */}
                    <path ref={gainRef} fill="var(--mark-2)" fillOpacity={0.45} />
                    <path ref={lossRef} fill="var(--out)" fillOpacity={0.45} />
                    {drag && <rect x={shape.xs[drag[0]]} width={shape.xs[drag[1]] - shape.xs[drag[0]]} y={0} height={height} fill="var(--ink)" fillOpacity={0.1} />}
                    <path ref={baseRef} fill="none" stroke="var(--ink)" strokeWidth={2} strokeDasharray="1 5" strokeLinecap="round" />
                    <path ref={lineRef} fill="none" stroke="var(--mark)" strokeWidth={3} strokeLinejoin="round" />
                    <g key={`${history.interval}${history.from}`} className="appear">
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
                    </g>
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

/** The paths of a shape on its way: the same four the chart rests on, from the samples. */
function sampledPaths({ top, base, end }: Shape, width: number, height: number) {
    const last = Math.max(1, Math.round(end * (SAMPLES - 1)));
    const y = (h: number) => (height - PAD.bottom - h * (height - PAD.bottom - PAD.top)).toFixed(1);
    const x = (i: number) => ((i / (SAMPLES - 1)) * width).toFixed(1);
    const along = (from: number, to: number, heightAt: (i: number) => number) => {
        const direction = Math.sign(to - from);
        return Array.from({ length: Math.abs(to - from) + 1 }, (_, n) => from + n * direction).map(i => `${x(i)},${y(heightAt(i))}`).join('L');
    };
    const under = along(last, 0, i => base[i]);
    return {
        line: `M${along(0, last, i => top[i])}`,
        base: `M${along(0, last, i => base[i])}`,
        gain: `M${along(0, last, i => Math.max(top[i], base[i]))}L${under}Z`,
        loss: `M${along(0, last, i => Math.min(top[i], base[i]))}L${under}Z`,
    };
}
