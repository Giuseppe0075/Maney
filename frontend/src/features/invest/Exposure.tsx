import { useMemo, useState } from 'react';
import { hierarchy, treemap, treemapSquarify } from 'd3-hierarchy';
import { useTranslation } from 'react-i18next';
import { useWidth } from '../../charts/useSize';
import { useRemembered } from '../../data/useRemembered';
import { EXPOSURE_DIMENSIONS, type ExposureDimension, type ExposureReport } from '../../types/analysis';
import { breakdownRows, unclassifiedInstruments, type BreakdownRow } from '../../utils/analysis';
import { useFormat } from '../../utils/format';
import { cx } from '../../ui/cx';
import { Segmented } from '../../ui/Segmented';
import { useSliceName } from './sliceName';

/** What is inside the funds: area is money. The same list next to it, for reading and for the smallest parts. */
export function Exposure({ report }: { report: ExposureReport }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [dimension, setDimension] = useRemembered<ExposureDimension>('maney.view.exposure', EXPOSURE_DIMENSIONS, 'COUNTRY');
    const [active, setActive] = useState<string | null>(null);
    const [ref, width] = useWidth();
    const nameOf = useSliceName(dimension);
    const height = width < 520 ? 320 : 400;
    const rows = useMemo(() => breakdownRows(report.dimensions[dimension], 7, 11), [report, dimension]);
    const missing = unclassifiedInstruments(report.instruments, dimension);

    const tiles = useMemo(() => {
        if (width === 0) return [];
        const root = hierarchy<{ children?: BreakdownRow[] } | BreakdownRow>({ children: rows }).sum(d => ('value' in d ? d.value : 0));
        return treemap<{ children?: BreakdownRow[] } | BreakdownRow>()
            .size([width, height])
            .paddingInner(3)
            .tile(treemapSquarify.ratio(1.3))(root)
            .leaves()
            .map(leaf => ({ row: leaf.data as BreakdownRow, x: leaf.x0, y: leaf.y0, w: leaf.x1 - leaf.x0, h: leaf.y1 - leaf.y0 }));
    }, [rows, width, height]);

    /** One hue, stronger for a larger part; the jump after the third keeps every label readable. Neutral without a name or data. */
    const shade = (row: BreakdownRow, position: number) =>
        row.kind === 'slice' ? `color-mix(in oklab, var(--mark) ${position < 3 ? 100 - position * 13 : Math.max(24, 60 - position * 5)}%, var(--stage))` : 'var(--fill-2)';

    return (
        <div>
            <Segmented
                size="sm"
                className="mb-5"
                label={t('analysis.breakdown.dimensionLabel')}
                value={dimension}
                onChange={setDimension}
                options={EXPOSURE_DIMENSIONS.map(value => ({ value, label: t(`analysis.breakdown.dimensions.${value}`) }))}
            />
            <div className="grid gap-8 lg:grid-cols-[1.6fr_1fr]">
                <div ref={ref} className="relative overflow-hidden rounded-3xl" style={{ height }} aria-hidden>
                    {tiles.map(({ row, x, y, w, h }) => {
                        const position = rows.indexOf(row);
                        const strong = row.kind === 'slice' && position < 3;
                        return (
                            <div
                                key={row.key}
                                onPointerEnter={() => setActive(row.key)}
                                onPointerLeave={() => setActive(null)}
                                className={cx('absolute overflow-hidden rounded-lg p-3 leading-tight transition-[left,top,width,height,opacity] duration-500', strong ? 'text-bg' : 'text-ink', active && active !== row.key && 'opacity-50')}
                                style={{ left: x, top: y, width: w, height: h, background: shade(row, position) }}
                            >
                                {w > 74 && h > 46 && (
                                    <>
                                        <span className={cx('block truncate font-semibold', w > 180 ? 'text-lg' : 'narrow text-sm')}>{nameOf(row)}</span>
                                        <span className="num text-sm">{fmt.fraction(row.weight, 1)}</span>
                                    </>
                                )}
                            </div>
                        );
                    })}
                </div>
                <ul className="grid content-start">
                    {rows.map(row => (
                        <li
                            key={row.key}
                            onPointerEnter={() => setActive(row.key)}
                            onPointerLeave={() => setActive(null)}
                            className={cx('flex items-baseline gap-3 border-b border-line py-2 text-[0.9375rem] transition-opacity last:border-0', active && active !== row.key && 'opacity-50')}
                        >
                            <span className="min-w-0 flex-1 truncate font-medium">{nameOf(row)}</span>
                            <span className="num text-sm text-ink-2">{fmt.money(row.value)}</span>
                            <span className="num w-14 text-right font-semibold">{fmt.fraction(row.weight, 1)}</span>
                        </li>
                    ))}
                </ul>
            </div>
            {(missing.length > 0 || dimension === 'CURRENCY') && (
                <p className="mt-4 max-w-prose text-sm text-ink-2">
                    {missing.length > 0 && t('analysis.breakdown.unclassifiedHelp', { names: missing.map(i => i.name).join(', ') })}{' '}
                    {dimension === 'CURRENCY' && t('analysis.breakdown.currencyNote')}
                </p>
            )}
        </div>
    );
}
