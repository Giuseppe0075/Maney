import { useId, useMemo, useState, type CSSProperties } from 'react';
import { useTranslation } from 'react-i18next';
import { useWidth } from '../../charts/useSize';
import type { FlowItem, FlowSummary } from '../../utils/flows';
import { useFormat } from '../../utils/format';
import { bandPath, foldSmall, layoutRiver, type RiverBand, type RiverNode } from '../../utils/river';
import { cx } from '../../ui/cx';

const SAVED = 'saved';
const FROM_SAVINGS = 'fromSavings';
const REST = 'rest';
/** Half a cent: below it a difference is rounding. */
const CENT = 0.005;

interface Props {
    summary: FlowSummary;
    selected: number | null;
    onSelect: (categoryId: number | null) => void;
}

const keyOf = (item: FlowItem) => String(item.id ?? 'none');
/** Kept per side: a category, or the rest, can be on both. */
const amountsOf = (nodes: readonly RiverNode[]) => new Map(nodes.map(node => [node.key, node.amount]));

/**
 * Where the money of the period came from and where it went, drawn to scale: every euro that enters on the left leaves
 * on the right, spent or kept. A destination is a button that filters the page.
 */
export function River({ summary, selected, onSelect }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [ref, width] = useWidth();
    const [hover, setHover] = useState<string | null>(null);
    const gradient = useId();
    const phone = width < 700;
    const height = phone ? 440 : 420;
    const content = Math.min(1280, width);
    // The page's own side padding (`page` in styles.css), so the labels line up with the text above.
    const inset = (width - content) / 2 + Math.min(40, Math.max(18, width * 0.04));

    const items = useMemo(() => new Map([...summary.sources, ...summary.destinations].map(item => [keyOf(item), item])), [summary]);
    const river = useMemo(() => {
        const sources: RiverNode[] = foldSmall(summary.sources.map(item => ({ key: keyOf(item), amount: item.amount })), 3, REST);
        const destinations: RiverNode[] = foldSmall(summary.destinations.map(item => ({ key: keyOf(item), amount: item.amount })), phone ? 7 : 8, REST);
        const incoming = sources.reduce((sum, s) => sum + s.amount, 0);
        const outgoing = destinations.reduce((sum, d) => sum + d.amount, 0);
        // The sides are the categories' totals: what is kept (or taken from savings) is their difference.
        if (incoming - outgoing > CENT) destinations.unshift({ key: SAVED, amount: incoming - outgoing });
        else if (outgoing - incoming > CENT) sources.push({ key: FROM_SAVINGS, amount: outgoing - incoming });
        return { ...layoutRiver(sources, destinations, height - 16, phone ? 38 : 34, 3, phone ? 36 : 44), amounts: { sources: amountsOf(sources), destinations: amountsOf(destinations) } };
    }, [summary, height, phone]);

    const nameOf = (key: string) => {
        if (key === SAVED) return t('flows.saved');
        if (key === FROM_SAVINGS) return t('flows.fromSavings');
        if (key === REST) return t('flows.rest');
        return items.get(key)?.name ?? t('flows.uncategorized');
    };
    const emojiOf = (key: string) => items.get(key)?.emoji;
    const selectable = (key: string) => key !== SAVED && key !== REST && key !== FROM_SAVINGS && items.get(key)?.id != null;
    const active = hover ?? (selected == null ? null : String(selected));
    const dim = (key: string) => active != null && active !== key;

    // On a phone, labels written under their band need room before the bands bend; a single source doesn't.
    const under = river.sources.some(band => !band.label.onBand);
    const trunk = phone ? (under ? { x0: width * 0.31, x1: width * 0.34 } : { x0: width * 0.2, x1: width * 0.24 }) : { x0: width * 0.33, x1: width * 0.345 };
    const ends = phone ? width * (under ? 0.5 : 0.46) : width * 0.6;
    // A band runs straight under its label, as far as there is room, so that its neighbours don't bend into it.
    const flat = Math.max(0, Math.min(inset + 150, trunk.x0 - (phone ? 34 : 90)));
    const at = (band: RiverBand): CSSProperties => ({ top: band.label.top, height: band.label.height });

    return (
        <div ref={ref} className="relative" style={{ height }}>
            {width > 0 && (
                <>
                    <svg width={width} height={height} aria-hidden className="block">
                        <defs>
                            <linearGradient id={gradient} gradientUnits="userSpaceOnUse" x1={trunk.x1} x2={ends} y1={0} y2={0}>
                                <stop offset="0" stopColor="var(--in)" />
                                <stop offset="0.45" stopColor="var(--turn)" />
                                <stop offset="1" stopColor="var(--out)" />
                            </linearGradient>
                        </defs>
                        {river.sources.map(band => (
                            <path key={band.key} d={bandPath(0, band.end, trunk.x0, band.trunk, flat)} fill={band.key === FROM_SAVINGS ? 'var(--ink)' : 'var(--in)'} fillOpacity={band.key === FROM_SAVINGS ? 0.35 : dim(band.key) ? 0.35 : 1} className="transition-[fill-opacity]" />
                        ))}
                        <rect x={trunk.x0 - 0.5} width={trunk.x1 - trunk.x0 + 1} y={river.trunk.top} height={river.trunk.bottom - river.trunk.top} fill="var(--in)" />
                        {river.destinations.map(band => (
                            <path
                                key={band.key}
                                d={bandPath(trunk.x1, band.trunk, ends, band.end)}
                                fill={band.key === SAVED ? 'var(--in)' : `url(#${CSS.escape(gradient)})`}
                                fillOpacity={dim(band.key) ? 0.25 : 1}
                                stroke="var(--stage)"
                                strokeWidth={1}
                                className={cx('transition-[fill-opacity]', selectable(band.key) && 'cursor-pointer')}
                                onPointerEnter={() => setHover(band.key)}
                                onPointerLeave={() => setHover(null)}
                                onClick={() => selectable(band.key) && onSelect(selected === Number(band.key) ? null : Number(band.key))}
                            />
                        ))}
                    </svg>
                    <ul aria-label={t('flows.sources')}>
                        {river.sources.map(band => (
                            <li
                                key={band.key}
                                className={cx('pointer-events-none absolute flex flex-col justify-center max-md:narrow', band.label.onBand && band.key !== FROM_SAVINGS ? 'text-bg' : 'text-ink', !band.label.onBand && 'on-ground')}
                                style={{ ...at(band), left: inset, maxWidth: phone ? (under ? flat - inset : trunk.x0 - inset + 20) : trunk.x0 - inset }}
                            >
                                <span className="truncate text-sm font-semibold max-md:text-xs">{nameOf(band.key)}</span>
                                <span className="num text-sm max-md:text-xs">{fmt.money(river.amounts.sources.get(band.key))}</span>
                            </li>
                        ))}
                    </ul>
                    <ul aria-label={t('flows.destinations')}>
                        {river.destinations.map(band => {
                            const amount = river.amounts.destinations.get(band.key) ?? 0;
                            const label = (
                                <>
                                    <span className="min-w-0 truncate">
                                        {emojiOf(band.key) && (
                                            <span aria-hidden className="mr-1.5">
                                                {emojiOf(band.key)}
                                            </span>
                                        )}
                                        {nameOf(band.key)}
                                    </span>
                                    <span aria-hidden className="min-w-3 flex-1 border-b border-ink/15 max-md:hidden" />
                                    <span className="num shrink-0 max-md:ml-auto">{fmt.money(amount)}</span>
                                </>
                            );
                            const look = cx(
                                'absolute flex items-center gap-2 text-left text-[0.9375rem] font-semibold transition-opacity max-md:narrow max-md:text-[0.8125rem]',
                                band.key === SAVED && 'text-up',
                                dim(band.key) && 'opacity-45',
                            );
                            const place = { ...at(band), left: ends + 8, right: inset };
                            return (
                                <li key={band.key} onPointerEnter={() => setHover(band.key)} onPointerLeave={() => setHover(null)}>
                                    {selectable(band.key) ? (
                                        <button
                                            type="button"
                                            aria-pressed={selected === Number(band.key)}
                                            className={cx(look, 'rounded-lg')}
                                            style={place}
                                            onClick={() => onSelect(selected === Number(band.key) ? null : Number(band.key))}
                                        >
                                            {label}
                                        </button>
                                    ) : (
                                        <span className={look} style={place}>
                                            {label}
                                        </span>
                                    )}
                                </li>
                            );
                        })}
                    </ul>
                </>
            )}
        </div>
    );
}
