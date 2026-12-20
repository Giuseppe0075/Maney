import type { CSSProperties } from 'react';
import type { AllocationKey } from '../../types/reports';

/** A categorical chart colour: the CSS variable of a slot (theme.ts), light and dark steps included. */
export const viz = (slot: number) => `var(--maney-viz-${slot})`;

/**
 * Which slot each series takes. A colour follows its entity across charts and filters, never its rank: liquidity is
 * always slot 1, investments slot 2, and so on.
 */
export const SERIES_COLOR = {
    liquidity: viz(1),
    investments: viz(2),
    invested: viz(3),
    income: viz(1),
    expense: viz(2),
    savingsRate: viz(3),
} as const;

/** Allocation parts in a fixed order, which is also their slot order and the order they are drawn in. */
export const ALLOCATION_ORDER: readonly AllocationKey[] = [
    'LIQUIDITY',
    'EQUITY',
    'BOND',
    'COMMODITY',
    'MONEY_MARKET',
    'OTHER',
    'OTHER_ASSETS',
];

export const allocationColor = (key: AllocationKey) => viz(ALLOCATION_ORDER.indexOf(key) + 1);

/** Chrome shared by every chart: solid horizontal hairlines only (Mantine's "x"), no tick marks, no dashes. */
export const CHART_CHROME = {
    gridAxis: 'x',
    strokeDasharray: '0',
    tickLine: 'none',
} as const;

/**
 * Bars and lines that move to their new values when the data changes (another year, another account) instead of
 * jumping there. Mantine turns Recharts' animation off; these props, spread into barProps or lineProps, turn it back on.
 */
export const CHART_MOTION = {
    isAnimationActive: true,
    animationDuration: 500,
    animationEasing: 'ease-in-out',
} as const;

/** Line charts put their last point on the right edge: room for its centred label ("dic 26*"). */
export const LINE_CHART_MARGIN = { right: 24 } as const;

/** Area fills are a wash of the series colour; the 2 px line on top carries it. */
export const AREA_FILL_OPACITY = 0.12;

/** Bars are thin: at most 24 px, whatever the width of their slot. */
export const MAX_BAR_WIDTH = 24;

/** First column of a wide table (inside a Card) that stays put while the rest scrolls sideways (phones). */
export const STICKY_CELL: CSSProperties = {
    position: 'sticky',
    left: 0,
    zIndex: 1,
    background: 'var(--maney-card-bg)',
};

/** Right-aligned figures that line up down a column. */
export const NUMERIC_CELL: CSSProperties = { fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' };

/**
 * Round ticks for an axis that includes zero (0, 7.500, 15.000…), so it reads in clean steps rather than in
 * fifths of the maximum. A negative minimum extends the axis below zero by the same step.
 */
export function niceTicks(min: number, max: number, steps = 4): number[] {
    const low = Math.min(min, 0);
    const high = Math.max(max, 0);
    if (high - low <= 0) return [0];
    const raw = (high - low) / steps;
    const magnitude = 10 ** Math.floor(Math.log10(raw));
    const step = ([1, 2, 2.5, 5, 10].find(f => f * magnitude >= raw) ?? 10) * magnitude;
    const ticks: number[] = [];
    // Multiply rather than add, so fractional steps (0,25) don't drift into 0,49999….
    const first = Math.floor(low / step + 1e-9);
    for (let i = first; ; i++) {
        const v = Number((i * step).toPrecision(12));
        ticks.push(v);
        if (v >= high - 1e-9) break;
    }
    return ticks;
}

/** Y-axis props for a money chart: the nice ticks and a domain that ends on them. */
export const moneyAxis = (values: number[], width = 72) => {
    const ticks = niceTicks(Math.min(0, ...values), Math.max(0, ...values));
    return { width, ticks, domain: [ticks[0], ticks[ticks.length - 1]] as [number, number] };
};

/** Share of the data's span added above and below a fitted axis, so the line never touches its edges. */
export const FITTED_AXIS_MARGIN = 0.05;

/**
 * Round ticks that fit the data instead of starting at zero, so small moves stay visible. The range grows by
 * `margin` of the span on each side, then out to steps of 1, 2 or 5 times a power of ten, never below
 * `minStep`. It doesn't go under zero when the data doesn't. A flat series gets a margin of its own value.
 */
export function fittedTicks(min: number, max: number, minStep = 0, margin = FITTED_AXIS_MARGIN, steps = 4): number[] {
    if (!Number.isFinite(min) || !Number.isFinite(max)) return [0];
    const span = max - min;
    const pad = span > 0 ? span * margin : Math.abs(max) * margin || 1;
    const low = min >= 0 ? Math.max(0, min - pad) : min - pad;
    const high = max + pad;
    const raw = (high - low) / steps;
    const magnitude = 10 ** Math.floor(Math.log10(raw));
    const step = Math.max(minStep, ([1, 2, 5, 10].find(f => f * magnitude >= raw) ?? 10) * magnitude);
    const first = Math.floor(low / step + 1e-9);
    const last = Math.ceil(high / step - 1e-9);
    return Array.from({ length: last - first + 1 }, (_, i) => Number(((first + i) * step).toPrecision(12)));
}

/**
 * Y-axis props for a money chart scaled to its data (see fittedTicks). Steps are at least a tenth of the compact
 * unit (100 € for thousands, 100k € for millions), so the compact labels (10,5 k €) are exact.
 */
export const fittedMoneyAxis = (values: number[], width = 72) => {
    const largest = Math.max(...values.map(Math.abs));
    const unit = largest >= 1e9 ? 1e9 : largest >= 1e6 ? 1e6 : largest >= 1e3 ? 1e3 : 1;
    const ticks = fittedTicks(Math.min(...values), Math.max(...values), unit / 10);
    return { width, ticks, domain: [ticks[0], ticks[ticks.length - 1]] as [number, number] };
};
