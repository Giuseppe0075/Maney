import { useMemo } from 'react';
import { max } from 'd3-array';
import { scaleLinear } from 'd3-scale';
import { area, curveMonotoneX } from 'd3-shape';
import { useTranslation } from 'react-i18next';
import { useScrub } from '../../charts/useScrub';
import { useWidth } from '../../charts/useSize';
import type { NetWorthMonth } from '../../types/reports';
import { useFormat } from '../../utils/format';

const HEIGHT = { phone: 230, wide: 320 };
const TOP = 26;

interface Props {
    months: NetWorthMonth[];
    index: number | null;
    onIndex: (index: number | null) => void;
    /** The month-end the page compares with; choosing a point moves it. */
    from: number;
    onFrom: (index: number) => void;
}

/** Net worth month by month: liquidity with the investments on top, from edge to edge of the stage. */
export function WorthChart({ months, index, onIndex, from, onFrom }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [ref, width] = useWidth();
    const height = width < 700 ? HEIGHT.phone : HEIGHT.wide;

    const { xs, y, cash, total } = useMemo(() => {
        const step = months.length > 1 ? width / (months.length - 1) : 0;
        const x = months.map((_, i) => i * step);
        const scale = scaleLinear([0, max(months, m => m.total) || 1], [height, TOP]);
        const shape = (low: (m: NetWorthMonth) => number, high: (m: NetWorthMonth) => number) =>
            area<NetWorthMonth>((_, i) => x[i], m => scale(low(m)), m => scale(high(m))).curve(curveMonotoneX)(months) ?? '';
        return { xs: x, y: scale, cash: shape(() => 0, m => m.liquidity), total: shape(m => m.liquidity, m => m.total) };
    }, [months, width, height]);

    const scrub = useScrub({
        xs,
        index,
        onIndex,
        onPick: i => i < months.length - 1 && onFrom(i),
        label: t('today.chartLabel'),
        valueText: i => `${fmt.month(months[i].month)}: ${fmt.money(months[i].total)}`,
    });

    const read = index == null ? null : months[index];
    const start = months[from];
    return (
        <div ref={ref} className="select-none" style={{ height }}>
            {width > 0 && months.length > 1 && (
                <svg width={width} height={height} className="block cursor-crosshair overflow-visible" {...scrub}>
                    <path d={cash} fill="var(--cash)" />
                    <path d={total} fill="var(--invested)" stroke="var(--stage)" strokeWidth={2} strokeLinejoin="round" />
                    {months.map((m, i) =>
                        m.month.endsWith('-01') && xs[i] < width - 40 ? (
                            <g key={m.month} aria-hidden>
                                <line x1={xs[i]} x2={xs[i]} y1={height - 8} y2={height} stroke="var(--bg)" strokeOpacity={0.7} />
                                <text x={xs[i] + 7} y={height - 10} className="num text-xs font-semibold" fill="var(--bg)">
                                    {m.month.slice(0, 4)}
                                </text>
                            </g>
                        ) : null,
                    )}
                    {start && (
                        <g aria-hidden>
                            <line x1={xs[from]} x2={xs[from]} y1={y(start.total)} y2={height} stroke="var(--ink)" strokeDasharray="2 4" strokeWidth={1.5} />
                            <circle cx={xs[from]} cy={y(start.total)} r={5} fill="var(--stage)" stroke="var(--ink)" strokeWidth={2} />
                        </g>
                    )}
                    {read && index != null && (
                        <g aria-hidden>
                            <line x1={xs[index]} x2={xs[index]} y1={0} y2={height} stroke="var(--ink)" strokeWidth={1.5} />
                            <circle cx={xs[index]} cy={y(read.total)} r={6} fill="var(--ink)" stroke="var(--stage)" strokeWidth={2} />
                        </g>
                    )}
                </svg>
            )}
        </div>
    );
}
