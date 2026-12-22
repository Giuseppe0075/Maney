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
