import { useMemo } from 'react';
import { max } from 'd3-array';
import { scaleLinear } from 'd3-scale';
import { area, curveMonotoneX } from 'd3-shape';
import { useTranslation } from 'react-i18next';
import { useScrub } from '../../charts/useScrub';
import { useWidth } from '../../charts/useSize';
import type { MonthEnd } from '../../types/reports';
import { useFormat } from '../../utils/format';
import { monthsBetween } from '../../utils/worth';

const HEIGHT = { phone: 230, wide: 320 };
const TOP = 26;
/** Room the words over the sheet's months need; with less, they go past the line. */
const SHEET_LABEL = 120;
const YEAR_LABEL = 40;
/** With less of the chart behind it, a year is written on the ground instead. */
const YEAR_HEIGHT = 26;

interface Props {
    months: MonthEnd[];
    /** How many of them, from the first, come from the imported sheet. */
    fromSheet: number;
    index: number | null;
    onIndex: (index: number | null) => void;
}

/**
 * Net worth month by month: liquidity with the investments on top, from edge to edge of the stage. The sheet's months are
 * paler and end at a line, where Maney's own begin.
 */
export function WorthChart({ months, fromSheet, index, onIndex }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [ref, width] = useWidth();
    const height = width < 700 ? HEIGHT.phone : HEIGHT.wide;

    const { xs, y, cash, total } = useMemo(() => {
        // Placed by date: the sheet may skip months.
        const span = months.length > 1 ? monthsBetween(months[0].month, months[months.length - 1].month) : 0;
        const x = months.map(m => (span > 0 ? (monthsBetween(months[0].month, m.month) / span) * width : 0));
        const scale = scaleLinear([0, max(months, m => m.total) || 1], [height, TOP]);
        const shape = (low: (m: MonthEnd) => number, high: (m: MonthEnd) => number) =>
            area<MonthEnd>((_, i) => x[i], m => scale(low(m)), m => scale(high(m))).curve(curveMonotoneX)(months) ?? '';
        return { xs: x, y: scale, cash: shape(() => 0, m => m.liquidity), total: shape(m => m.liquidity, m => m.total) };
    }, [months, width, height]);

    const scrub = useScrub({
        xs,
        index,
        onIndex,
        label: t('worth.chartLabel'),
        valueText: i => `${fmt.month(months[i].month)}: ${fmt.money(months[i].total)}`,
    });

    const read = index == null ? null : months[index];
    // Without a month of Maney's, all of it is the sheet's.
    const border = fromSheet > 0 ? (xs[fromSheet] ?? width) : 0;
    return (
        <div ref={ref} className="select-none" style={{ height }}>
            {width > 0 && months.length > 1 && (
                <svg width={width} height={height} className="block cursor-crosshair overflow-visible" {...scrub}>
                    <path d={cash} fill="var(--cash)" />
                    <path d={total} fill="var(--invested)" stroke="var(--stage)" strokeWidth={2} strokeLinejoin="round" />
                    {border > 0 && (
                        <g aria-hidden>
                            <rect x={0} y={0} width={border} height={height} fill="var(--stage)" fillOpacity={0.5} />
                            {border < width && <line x1={border} x2={border} y1={0} y2={height} stroke="var(--ink)" strokeOpacity={0.5} strokeDasharray="2 4" />}
                            <text x={border < SHEET_LABEL ? border + 8 : border - 8} y={13} textAnchor={border < SHEET_LABEL ? 'start' : 'end'} className="text-xs font-semibold" fill="var(--ink)">
                                {border < SHEET_LABEL ? t('worth.sheet.until') : t('worth.sheet.from')}
                            </text>
                        </g>
                    )}
                    {months.map((m, i) =>
                        m.month.endsWith('-01') && xs[i] < width - YEAR_LABEL && !(xs[i] < border && xs[i] > border - YEAR_LABEL) ? (
                            <g key={m.month} aria-hidden>
                                <line x1={xs[i]} x2={xs[i]} y1={height - 8} y2={height} stroke="var(--bg)" strokeOpacity={0.7} />
                                <text x={xs[i] + 7} y={height - 10} className="num text-xs font-semibold" fill={i < fromSheet || height - y(m.total) < YEAR_HEIGHT ? 'var(--ink)' : 'var(--bg)'}>
                                    {m.month.slice(0, 4)}
                                </text>
                            </g>
                        ) : null,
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
