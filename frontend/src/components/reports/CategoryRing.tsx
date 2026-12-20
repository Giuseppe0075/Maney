import { useEffect, useState, type KeyboardEvent, type PointerEvent, type ReactNode } from 'react';
import { useReducedMotion } from '@mantine/hooks';
import { Box, Flex, Group, SegmentedControl, Stack, Text, UnstyledButton } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import type { CashFlow } from '../../types/reports';
import { useFormat } from '../../utils/format';
import { COUNT_UP_FAST_MS } from '../../hooks/useCountUp';
import { CountUp } from '../CountUp';
import { categoryRing, type CashFlowSide, type RingPart, type RingSlice } from '../../utils/reports';
import { NUMERIC_CELL, viz } from '../charts/style';
import classes from './CategoryRing.module.css';

// The drawing's own units: the ring scales with its box, up to SIZE pixels.
const SIZE = 256;
const CENTER = SIZE / 2;
const INNER = 66;
const OUTER = 98;
const PARTS_INNER = 102;
const PARTS_OUTER = 116;
/** How far the chosen slice moves out of the ring. */
const EXPLODE = 8;
const FULL = 2 * Math.PI;
/** On a wide screen the amounts stay near their names. */
/** The width of what can sit beside the ring (the month's two bars). */
export const ASIDE_WIDTH = 112;
const LIST_MAX_WIDTH = 520;

const sliceColor = (slice: RingSlice) => (slice.slot === null ? 'var(--maney-slice-small)' : viz(slice.slot));

/** Subcategories in shades of their category's colour, from full to a light wash. */
const partColor = (color: string, index: number, count: number) =>
    `color-mix(in srgb, ${color} ${Math.round(100 - (count > 1 ? (index * 60) / (count - 1) : 0))}%, var(--maney-card-bg))`;

const point = (radius: number, angle: number) =>
    `${(CENTER + radius * Math.sin(angle)).toFixed(3)} ${(CENTER - radius * Math.cos(angle)).toFixed(3)}`;

/** A ring segment between two angles (0 at the top, clockwise), as an SVG path. */
function arc(inner: number, outer: number, from: number, to: number): string {
    // A whole ring can't be one arc: stop just short of it.
    const end = Math.min(to, from + FULL - 1e-4);
    const large = end - from > Math.PI ? 1 : 0;
    return [
        `M ${point(outer, from)}`,
        `A ${outer} ${outer} 0 ${large} 1 ${point(outer, end)}`,
        `L ${point(inner, end)}`,
        `A ${inner} ${inner} 0 ${large} 0 ${point(inner, from)}`,
        'Z',
    ].join(' ');
}

/** Start and end angle of each item, in proportion to its value, over `from`…`to`. */
function angles<T extends { value: number }>(items: T[], from = 0, to = FULL): { item: T; from: number; to: number }[] {
    const total = items.reduce((sum, item) => sum + item.value, 0);
    let at = from;
    return items.map(item => {
        const start = at;
        at += total > 0 ? ((to - from) * item.value) / total : 0;
        return { item, from: start, to: at };
    });
}

const label = (part: { name: string | null; emoji: string | null }, fallback: string) =>
    `${part.emoji ? `${part.emoji} ` : ''}${part.name ?? fallback}`;

function onActivate(action: () => void) {
    return (event: KeyboardEvent) => {
        if (event.key === 'Enter' || event.key === ' ') {
            event.preventDefault();
            action();
        }
    };
}

/** A slice where it is drawn: its angles and the category it shows. */
interface Placed {
    key: string;
    from: number;
    to: number;
    slice: RingSlice;
    /** Gone from the new month (or side): it shrinks away and can't be chosen. */
    leaving?: boolean;
}

interface Sweep {
    start: Map<string, Placed>;
    end: Placed[];
}

/** As long as the bars take to reach their new heights (CHART_MOTION). */
const SWEEP_MS = 500;
const easeInOut = (p: number) => (p < 0.5 ? 4 * p ** 3 : 1 - (-2 * p + 2) ** 3 / 2);
const lerp = (a: number, b: number, p: number) => a + (b - a) * p;

/** The ring part way through a sweep: slices move to their new angles, new ones grow from their middle, gone ones shrink to theirs. */
function sweepFrame({ start, end }: Sweep, progress: number): Placed[] {
    const p = easeInOut(progress);
    const keys = new Set(end.map(item => item.key));
    const moving = end.map(item => {
        const middle = (item.from + item.to) / 2;
        const from = start.get(item.key) ?? { from: middle, to: middle };
        return { ...item, from: lerp(from.from, item.from, p), to: lerp(from.to, item.to, p) };
    });
    const leaving = [...start.values()]
        .filter(item => !keys.has(item.key))
        .map(item => {
            const middle = (item.from + item.to) / 2;
            return { ...item, from: lerp(item.from, middle, p), to: lerp(item.to, middle, p), leaving: true };
        });
    return [...moving, ...leaving];
}

/**
 * The slices to draw: when the month or side changes they glide to their new angles instead of jumping there, starting
 * from what is on screen (a change in the middle of a sweep carries on from there).
 */
function useSweep(placed: Placed[]): Placed[] {
    const reduced = useReducedMotion();
    const signature = placed.map(item => `${item.key}:${item.from.toFixed(5)}:${item.to.toFixed(5)}`).join('|');
    const [shown, setShown] = useState({ signature, placed });
    const [sweep, setSweep] = useState<Sweep | null>(null);
    const [progress, setProgress] = useState(0);

    // Adjusting state while rendering, so the old ring stays on screen until the first frame.
    if (signature !== shown.signature) {
        const onScreen = sweep ? sweepFrame(sweep, progress) : shown.placed;
        setShown({ signature, placed });
        setProgress(0);
        setSweep(reduced ? null : { start: new Map(onScreen.map(item => [item.key, item])), end: placed });
    }

    useEffect(() => {
        if (!sweep) return;
        let id = 0;
        let start: number | null = null;
        const step = (now: number) => {
            start ??= now;
            const p = Math.min(1, (now - start) / SWEEP_MS);
            if (p >= 1) {
                setSweep(null);
                return;
            }
            setProgress(p);
            id = requestAnimationFrame(step);
        };
        id = requestAnimationFrame(step);
        return () => cancelAnimationFrame(id);
    }, [sweep]);

    return sweep ? sweepFrame(sweep, progress) : placed;
}

function Dot({ color }: { color: string }) {
    return <Box component="span" w={10} h={10} bg={color} className={classes.dot} style={{ borderRadius: '50%', flexShrink: 0 }} aria-hidden />;
}

/**
 * Colour slots rank a year's categories, so another year can give a category another colour. While the ring is on
 * screen, a category that keeps a colour keeps the same one; one that gets a colour takes a free slot, biggest first.
 */
function useSteadySlots(slices: RingSlice[]): RingSlice[] {
    const [memory, setMemory] = useState<ReadonlyMap<string, number>>(() => new Map());
    const colored = slices.filter(slice => slice.slot !== null).sort((a, b) => (a.slot ?? 0) - (b.slot ?? 0));
    const assigned = new Map<string, number>();
    const used = new Set<number>();
    for (const slice of colored) {
        const kept = memory.get(slice.key);
        if (kept !== undefined && !used.has(kept)) {
            assigned.set(slice.key, kept);
            used.add(kept);
        }
    }
    for (const slice of colored) {
        if (assigned.has(slice.key)) continue;
        let free = 1;
        while (used.has(free)) free++;
        assigned.set(slice.key, free);
        used.add(free);
    }
    // Categories out of sight keep their colour for later, unless it has gone to another one.
    const next = new Map([...memory].filter(([key, slot]) => assigned.has(key) || !used.has(slot)));
    assigned.forEach((slot, key) => next.set(key, slot));
    if (next.size !== memory.size || [...next].some(([key, slot]) => memory.get(key) !== slot)) setMemory(next);
    return slices.map(slice => (slice.slot === null ? slice : { ...slice, slot: assigned.get(slice.key) ?? slice.slot }));
}

/**
 * Income or expenses of a month (or of the whole year) by category: a ring with one slice per category and the list of
 * them beside it. Choosing a category, in either, moves its slice out of the ring and splits it into its subcategories
 * on an outer ring; choosing it again, or the middle of the ring, puts it back. {@code side} can be held by the parent
 * (with {@code onSideChange}); {@code aside} sits next to the ring, at its height, on every screen.
 */
export function CategoryBreakdown({
    cashFlow,
    month,
    side: heldSide,
    onSideChange,
    aside,
}: {
    cashFlow: CashFlow;
    month: string | null;
    side?: CashFlowSide;
    onSideChange?: (side: CashFlowSide) => void;
    aside?: ReactNode;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [ownSide, setOwnSide] = useState<CashFlowSide>('expense');
    const side = heldSide ?? ownSide;
    const setSide = (value: CashFlowSide) => {
        setOwnSide(value);
        onSideChange?.(value);
    };
    const [chosen, setChosen] = useState<string | null>(null);
    const [hovered, setHovered] = useState<string | null>(null);

    const index = month === null ? null : cashFlow.months.indexOf(month);
    const ranked = categoryRing(cashFlow, index === -1 ? null : index, side);
    const slices = useSteadySlots(ranked.slices);
    const total = ranked.total;
    // A choice from another month or side that has no such slice is forgotten.
    const selected = slices.find(slice => slice.key === chosen) ?? null;
    const toggle = (key: string) => setChosen(selected?.key === key ? null : key);
    const drawn = useSweep(angles(slices).map(({ item, from, to }) => ({ key: item.key, from, to, slice: item })));
    const ratio = (value: number, of: number) => (of > 0 ? value / of : null);
    const percent = (value: number | null) => fmt.fraction(value, 1);
    const share = (value: number, of: number) => percent(ratio(value, of));
    const sliceLabel = (slice: RingSlice) => label(slice, t('reports.uncategorized'));
    const partLabel = (part: RingPart) => label(part, t('reports.other'));

    // Only a mouse hovers: a tap would leave the other slices dimmed.
    const hover = (key: string) => ({
        onPointerEnter: (event: PointerEvent) => event.pointerType === 'mouse' && setHovered(key),
        onPointerLeave: () => setHovered(null),
    });

    // The middle names what the pointer is on, else the chosen category, else the side's total.
    const focus = slices.find(slice => slice.key === hovered) ?? selected;

    return (
        <Stack gap="sm">
            <SegmentedControl
                size="xs"
                value={side}
                onChange={value => setSide(value as CashFlowSide)}
                data={[
                    { value: 'expense', label: t('reports.expense') },
                    { value: 'income', label: t('reports.income') },
                ]}
                style={{ alignSelf: 'flex-start' }}
            />
            {slices.length === 0 ? (
                <Group gap="lg" align="center" wrap="nowrap">
                    {aside}
                    <Text size="sm" c="dimmed">
                        {t('liquidity.categories.none')}
                    </Text>
                </Group>
            ) : (
                // The ring keeps its size; the list takes the rest of the width, or goes under it on a narrow screen.
                <Flex direction={{ base: 'column', md: 'row' }} gap="lg" align={{ base: 'stretch', md: 'flex-start' }}>
                    <Group
                        gap="md"
                        wrap="nowrap"
                        align="center"
                        justify="center"
                        style={{ flex: 'none' }}
                        // With something beside it, the ring shrinks on a narrow screen and keeps its size on a wide one.
                        w={aside ? { base: '100%', md: SIZE + ASIDE_WIDTH + 16 } : '100%'}
                        maw={aside ? undefined : SIZE}
                        mx={{ base: aside ? 0 : 'auto', md: 0 }}
                    >
                    <Box pos="relative" w="100%" maw={SIZE} style={aside ? { flex: '1 1 0', minWidth: 0 } : { flex: 'none' }}>
                        <svg viewBox={`0 0 ${SIZE} ${SIZE}`} width="100%" style={{ display: 'block' }} role="group" aria-label={t('liquidity.categories.title')}>
                            {/* The hole: a click there puts the chosen slice back. */}
                            <circle
                                cx={CENTER}
                                cy={CENTER}
                                r={INNER}
                                fill="transparent"
                                onClick={() => setChosen(null)}
                                style={{ cursor: selected ? 'pointer' : 'default' }}
                            />
                            {/* In a fixed order, not by size: a slice moved in the page would drop its colour fade. */}
                            {[...drawn].sort((a, b) => (a.key < b.key ? -1 : a.key > b.key ? 1 : 0)).map(({ slice, from, to, leaving }) => {
                                if (to - from < 1e-4) return null;
                                const color = sliceColor(slice);
                                if (leaving) {
                                    return (
                                        <path
                                            key={slice.key}
                                            d={arc(INNER, OUTER, from, to)}
                                            fill={color}
                                            stroke="var(--maney-card-bg)"
                                            strokeWidth={1.5}
                                            style={{ pointerEvents: 'none' }}
                                        />
                                    );
                                }
                                const isSelected = slice.key === selected?.key;
                                const middle = (from + to) / 2;
                                const dx = isSelected ? EXPLODE * Math.sin(middle) : 0;
                                const dy = isSelected ? -EXPLODE * Math.cos(middle) : 0;
                                return (
                                    <g
                                        key={slice.key}
                                        className={classes.slice}
                                        style={{
                                            transform: `translate(${dx}px, ${dy}px)`,
                                            opacity: hovered !== null && hovered !== slice.key ? 0.55 : 1,
                                        }}
                                        role="button"
                                        tabIndex={0}
                                        aria-pressed={isSelected}
                                        aria-label={t('liquidity.categories.slice', {
                                            name: sliceLabel(slice),
                                            amount: fmt.money(slice.value),
                                            share: share(slice.value, total),
                                        })}
                                        onClick={() => toggle(slice.key)}
                                        onKeyDown={onActivate(() => toggle(slice.key))}
                                        {...hover(slice.key)}
                                    >
                                        <path d={arc(INNER, OUTER, from, to)} style={{ fill: color }} stroke="var(--maney-card-bg)" strokeWidth={1.5} />
                                        {isSelected && slice.parts.length > 0 && (
                                            <g key={`${side}:${slice.key}`} className={classes.parts}>
                                                {angles(slice.parts, from, to).map(({ item: part, from: start, to: end }, i) => (
                                                    <path
                                                        key={part.key}
                                                        d={arc(PARTS_INNER, PARTS_OUTER, start, end)}
                                                        style={{ fill: partColor(color, i, slice.parts.length) }}
                                                        stroke="var(--maney-card-bg)"
                                                        strokeWidth={1}
                                                    >
                                                        <title>{`${partLabel(part)}: ${fmt.money(part.value)}`}</title>
                                                    </path>
                                                ))}
                                            </g>
                                        )}
                                    </g>
                                );
                            })}
                        </svg>
                        <Stack
                            gap={0}
                            align="center"
                            justify="center"
                            pos="absolute"
                            top="50%"
                            left="50%"
                            w="44%"
                            style={{ transform: 'translate(-50%, -50%)', pointerEvents: 'none', textAlign: 'center' }}
                        >
                            <Text size="xs" c="dimmed" lineClamp={2}>
                                {focus ? sliceLabel(focus) : month ? fmt.month(month) : t('liquidity.categories.wholeYear', { year: cashFlow.months[0]?.slice(0, 4) })}
                            </Text>
                            <Text fw={700} style={NUMERIC_CELL}>
                                <CountUp value={focus ? focus.value : total} format={fmt.money} duration={hovered ? COUNT_UP_FAST_MS : undefined} />
                            </Text>
                            {focus && (
                                <Text size="xs" c="dimmed" style={NUMERIC_CELL}>
                                    <CountUp
                                        value={ratio(focus.value, total)}
                                        format={percent}
                                        amount={false}
                                        duration={hovered ? COUNT_UP_FAST_MS : undefined}
                                    />
                                </Text>
                            )}
                        </Stack>
                    </Box>
                    {aside}
                    </Group>

                    <Stack gap={2} component="ul" m={0} p={0} style={{ listStyle: 'none', flex: 1, minWidth: 0, maxWidth: LIST_MAX_WIDTH }}>
                        {slices.map(slice => {
                            const isSelected = slice.key === selected?.key;
                            const color = sliceColor(slice);
                            return (
                                <Box component="li" key={slice.key}>
                                    <UnstyledButton
                                        w="100%"
                                        px={6}
                                        py={4}
                                        onClick={() => toggle(slice.key)}
                                        {...hover(slice.key)}
                                        aria-pressed={isSelected}
                                        style={{
                                            borderRadius: 'var(--mantine-radius-sm)',
                                            background: isSelected || hovered === slice.key ? 'var(--mantine-color-default-hover)' : undefined,
                                        }}
                                    >
                                        <Group gap="xs" wrap="nowrap" preventGrowOverflow={false}>
                                            <Dot color={color} />
                                            <Text size="sm" fw={isSelected ? 600 : 400} lineClamp={1} style={{ flex: 1, minWidth: 0 }}>
                                                {sliceLabel(slice)}
                                            </Text>
                                            <Text size="sm" style={NUMERIC_CELL}>
                                                <CountUp value={slice.value} format={fmt.money} />
                                            </Text>
                                            <Text size="xs" c="dimmed" w={44} ta="right" style={NUMERIC_CELL}>
                                                <CountUp value={ratio(slice.value, total)} format={percent} amount={false} />
                                            </Text>
                                        </Group>
                                    </UnstyledButton>
                                    {isSelected && slice.parts.length > 0 && (
                                        <Stack gap={2} component="ul" m={0} mb={4} p={0} pl={26} style={{ listStyle: 'none' }}>
                                            {slice.parts.map((part, i) => (
                                                <Group component="li" key={part.key} gap="xs" wrap="nowrap" preventGrowOverflow={false} px={6} py={2}>
                                                    <Dot color={partColor(color, i, slice.parts.length)} />
                                                    <Text size="xs" c="dimmed" lineClamp={1} style={{ flex: 1, minWidth: 0 }}>
                                                        {partLabel(part)}
                                                    </Text>
                                                    <Text size="xs" style={NUMERIC_CELL}>
                                                        <CountUp value={part.value} format={fmt.money} />
                                                    </Text>
                                                    <Text size="xs" c="dimmed" w={44} ta="right" style={NUMERIC_CELL}>
                                                        <CountUp value={ratio(part.value, slice.value)} format={percent} amount={false} />
                                                    </Text>
                                                </Group>
                                            ))}
                                        </Stack>
                                    )}
                                </Box>
                            );
                        })}
                    </Stack>
                </Flex>
            )}
        </Stack>
    );
}
