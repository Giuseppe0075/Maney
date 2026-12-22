import { useMemo } from 'react';
import { extent } from 'd3-array';
import { scaleLinear, scaleSqrt } from 'd3-scale';
import { area, line } from 'd3-shape';
import { useTranslation } from 'react-i18next';
import { useWidth } from '../../charts/useSize';
import { Glow, Knob } from '../../charts/Glow';
import { endMargin } from '../../charts/endMargin';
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
        const x = scaleLinear([first, time(prices[prices.length - 1].date)], [14, width - endMargin(width)]);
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
            area: area<PricePoint>(at, height - PAD.bottom, p => y(p.price))(prices) ?? '',
        };
    }, [prices, trades, averageCost, width, height]);
    const scrub = useScrub({ xs: shape.xs, index, onIndex, label: t('instrument.chart'), valueText: i => `${fmt.date(prices[i].date)}: ${fmt.price(prices[i].price, 'EUR')}` });
    const last = prices.length - 1;
    const at = index != null && prices[index] ? index : last;
    const every = Math.max(1, Math.ceil(prices.length / Math.max(2, Math.floor(width / 130))));
    return (
        <div ref={ref} style={{ height }}>
            {width > 0 && (
                <svg width={width} height={height} className="block cursor-crosshair" {...scrub}>
                    <Glow area={shape.area} end={{ x: shape.xs[last], y: shape.y(prices[last].price) }} reach={Math.min(90, width - shape.xs[last])} height={height - PAD.bottom} />
                    {averageCost != null && <line x1={0} x2={width} y1={shape.y(averageCost)} y2={shape.y(averageCost)} stroke="var(--ink-2)" strokeWidth={2} strokeDasharray="2 6" strokeLinecap="round" />}
                    <path d={shape.line} fill="none" stroke="var(--mark)" strokeWidth={3} strokeLinejoin="round" />
                    {trades.map(trade => (
                        <circle
                            key={trade.id}
                            cx={shape.x(time(trade.date))}
                            cy={shape.y(trade.unitPrice)}
                            r={shape.size(trade.amount)}
                            fill={trade.side === 'BUY' ? 'var(--sun)' : 'var(--stage)'}
                            stroke="var(--ink)"
                            strokeWidth={2}
                        />
                    ))}
                    {prices.map((p, i) =>
                        i % every === 0 && shape.xs[i] > 30 && shape.xs[i] < width - 30 ? (
                            <text key={p.date} x={shape.xs[i]} y={height - 10} textAnchor="middle" className="num text-xs font-medium" fill="var(--ink-2)">
                                {fmt.monthShort(monthOf(p.date))}
                            </text>
                        ) : null,
                    )}
                    <Knob x={shape.xs[at]} y={shape.y(prices[at].price)} reading={index != null} />
                </svg>
            )}
        </div>
    );
}
