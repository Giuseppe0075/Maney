import { useMemo } from 'react';
import { extent } from 'd3-array';
import { scaleLinear, scaleSqrt } from 'd3-scale';
import { area, line } from 'd3-shape';
import { useTranslation } from 'react-i18next';
import { useWidth } from '../../charts/useSize';
import { useScrub } from '../../charts/useScrub';
import type { Trade } from '../../types/investments';
import { monthOf, useFormat } from '../../utils/format';
import type { PricePoint } from '../../utils/returns';

const PAD = { top: 26, bottom: 36 };
const time = (iso: string) => Date.parse(iso);

interface Props {
    prices: PricePoint[];
    trades: Trade[];
    averageCost: number | null;
    index: number | null;
    onIndex: (index: number | null) => void;
}

/** The price with your own moves on it: a dot for each purchase (its area is the money), a ring for each sale, and the average you paid. */
export function PriceChart({ prices, trades, averageCost, index, onIndex }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [ref, width] = useWidth();
    const height = width < 700 ? 250 : 330;
    const shape = useMemo(() => {
        const first = Math.min(time(prices[0].date), ...trades.map(x => time(x.date)));
        const x = scaleLinear([first, time(prices[prices.length - 1].date)], [14, width]);
        const [low = 0, high = 1] = extent([...prices.map(p => p.price), ...trades.map(x => x.unitPrice), ...(averageCost == null ? [] : [averageCost])]);
        const room = (high - low) * 0.12 || 1;
        const y = scaleLinear([low - room, high + room], [height - PAD.bottom, PAD.top]);
        const size = scaleSqrt([0, Math.max(1, ...trades.map(x => x.amount))], [1.5, width < 700 ? 4.5 : 7]);
        const xs = prices.map(p => x(time(p.date)));
        const at = (_: PricePoint, i: number) => xs[i];
        return {
            x,
            y,
            size,
            xs,
            line: line<PricePoint>(at, p => y(p.price))(prices) ?? '',
            area: area<PricePoint>(at, height, p => y(p.price))(prices) ?? '',
        };
    }, [prices, trades, averageCost, width, height]);
    const scrub = useScrub({ xs: shape.xs, index, onIndex, label: t('instrument.chart'), valueText: i => `${fmt.date(prices[i].date)}: ${fmt.price(prices[i].price, 'EUR')}` });
    const every = Math.max(1, Math.ceil(prices.length / Math.max(2, Math.floor(width / 130))));
    return (
        <div ref={ref} style={{ height }}>
            {width > 0 && (
                <svg width={width} height={height} className="block cursor-crosshair" {...scrub}>
                    <path d={shape.area} fill="var(--mark-2)" fillOpacity={0.35} />
                    {averageCost != null && <line x1={0} x2={width} y1={shape.y(averageCost)} y2={shape.y(averageCost)} stroke="var(--ink)" strokeWidth={2} strokeDasharray="1 5" strokeLinecap="round" />}
                    <path d={shape.line} fill="none" stroke="var(--mark)" strokeWidth={3} strokeLinejoin="round" />
                    {trades.map(trade => (
                        <circle
                            key={trade.id}
                            cx={shape.x(time(trade.date))}
                            cy={shape.y(trade.unitPrice)}
                            r={shape.size(trade.amount)}
                            fill={trade.side === 'BUY' ? 'var(--mark)' : 'var(--stage)'}
                            stroke={trade.side === 'BUY' ? 'var(--stage)' : 'var(--ink)'}
                            strokeWidth={2}
                        />
                    ))}
                    {prices.map((p, i) =>
                        i % every === 0 && shape.xs[i] > 30 && shape.xs[i] < width - 30 ? (
                            <text key={p.date} x={shape.xs[i]} y={height - 10} textAnchor="middle" className="num text-xs font-medium" fill="var(--ink)" fillOpacity={0.75}>
                                {fmt.monthShort(monthOf(p.date))}
                            </text>
                        ) : null,
                    )}
                    {index != null && prices[index] && (
                        <>
                            <line x1={shape.xs[index]} x2={shape.xs[index]} y1={0} y2={height} stroke="var(--ink)" strokeWidth={1.5} />
                            <circle cx={shape.xs[index]} cy={shape.y(prices[index].price)} r={6} fill="var(--ink)" stroke="var(--stage)" strokeWidth={2} />
                        </>
                    )}
                </svg>
            )}
        </div>
    );
}
