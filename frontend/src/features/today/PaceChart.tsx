import { useState } from 'react';
import { scaleLinear } from 'd3-scale';
import { curveStepAfter, line } from 'd3-shape';
import { useTranslation } from 'react-i18next';
import { useScrub } from '../../charts/useScrub';
import { useWidth } from '../../charts/useSize';
import { useFormat } from '../../utils/format';
import type { Pace } from '../../utils/story';
import { Swatch } from '../../ui/Section';

const HEIGHT = 220;
const PAD = { top: 12, bottom: 24, right: 8 };

/** Spending since the 1st, day by day, against the average of the months before. */
export function PaceChart({ pace, month }: { pace: Pace; month: string }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [ref, width] = useWidth();
    const [index, setIndex] = useState<number | null>(null);
    const x = scaleLinear([0, pace.daysInMonth - 1], [0, Math.max(1, width - PAD.right)]);
    const top = Math.max(1, ...pace.current, ...(pace.usual ?? []));
    const y = scaleLinear([0, top], [HEIGHT - PAD.bottom, PAD.top]);
    const path = line<number>((_, i) => x(i), y).curve(curveStepAfter);
    const day = index ?? pace.today - 1;
    const current = pace.current[Math.min(day, pace.current.length - 1)];
    const usual = pace.usual?.[day];
    const date = `${month}-${String(day + 1).padStart(2, '0')}`;
    const scrub = useScrub({
        xs: Array.from({ length: pace.daysInMonth }, (_, i) => x(i)),
        index,
        onIndex: setIndex,
        label: t('today.pace.label'),
        valueText: i =>
            [
                fmt.dayShort(`${month}-${String(i + 1).padStart(2, '0')}`),
                i < pace.current.length ? `${t('today.pace.now')} ${fmt.money(pace.current[i])}` : null,
                pace.usual ? `${t('today.pace.usual')} ${fmt.money(pace.usual[i])}` : null,
            ]
                .filter(Boolean)
                .join(', '),
    });

    return (
        <div>
            <dl className="mb-4 flex flex-wrap gap-x-8 gap-y-2" aria-live="off">
                <div>
                    <dt className="flex items-center gap-2 text-sm text-ink-2">
                        <Swatch color="var(--out)" />
                        {t('today.pace.now')}
                    </dt>
                    <dd className="num title text-xl">{day < pace.current.length ? fmt.money(current) : '—'}</dd>
                </div>
                {usual != null && (
                    <div>
                        <dt className="flex items-center gap-2 text-sm text-ink-2">
                            <span aria-hidden className="w-3 border-t-2 border-dashed border-ink-2" />
                            {t('today.pace.usual')}
                        </dt>
                        <dd className="num title text-xl">{fmt.money(usual)}</dd>
                    </div>
                )}
                <div className="ml-auto text-right">
                    <dt className="text-sm text-ink-2">{t('today.pace.upTo')}</dt>
                    <dd className="num title text-xl">{fmt.dayShort(date)}</dd>
                </div>
            </dl>
            <div ref={ref} style={{ height: HEIGHT }}>
                {width > 0 && (
                    <svg width={width} height={HEIGHT} className="block cursor-crosshair overflow-visible" {...scrub}>
                        <line x1={0} x2={width} y1={HEIGHT - PAD.bottom} y2={HEIGHT - PAD.bottom} stroke="var(--line)" />
                        {[1, 8, 15, 22, pace.daysInMonth].map(d => (
                            <text key={d} x={x(d - 1)} y={HEIGHT - 6} textAnchor={d === 1 ? 'start' : d === pace.daysInMonth ? 'end' : 'middle'} className="num text-xs" fill="var(--ink-2)">
                                {d}
                            </text>
                        ))}
                        {pace.usual && <path d={path(pace.usual) ?? ''} fill="none" stroke="var(--ink-2)" strokeWidth={2} strokeDasharray="2 5" strokeLinecap="round" />}
                        <path d={path(pace.current) ?? ''} fill="none" stroke="var(--out)" strokeWidth={3} strokeLinejoin="round" strokeLinecap="round" />
                        {index != null && <line x1={x(index)} x2={x(index)} y1={0} y2={HEIGHT - PAD.bottom} stroke="var(--ink)" strokeWidth={1.5} />}
                        {day < pace.current.length && <circle cx={x(day)} cy={y(current)} r={5} fill="var(--out)" stroke="var(--bg)" strokeWidth={2} />}
                    </svg>
                )}
            </div>
        </div>
    );
}
