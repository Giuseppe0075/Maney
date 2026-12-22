/** The geometry that lets one chart line flow into another: any series becomes the same number of samples. */

/** Samples across a chart: one every few pixels, few enough to redraw every frame. */
export const SAMPLES = 480;

/**
 * `ys` read at evenly spaced places from 0 to 1; `xs` (0…1, ascending) places the points. Between two points the line is
 * straight or, with `step`, stays at the first until the second. Outside the points it stays level.
 */
export function resample(xs: readonly number[], ys: readonly number[], step = false, samples = SAMPLES): number[] {
    const last = ys.length - 1;
    if (last < 0) return [];
    let i = 0;
    return Array.from({ length: samples }, (_, s) => {
        const x = s / (samples - 1);
        if (x <= xs[0]) return ys[0];
        if (x >= xs[last]) return ys[last];
        while (i < last - 1 && x >= xs[i + 1]) i++;
        return step ? ys[i] : ys[i] + ((ys[i + 1] - ys[i]) * (x - xs[i])) / (xs[i + 1] - xs[i] || 1);
    });
}

/** Fast at first, then a long settle. */
export const settle = (p: number) => 1 - (1 - p) ** 4;

export const mix = (from: readonly number[], to: readonly number[], p: number) => to.map((y, i) => from[i] + (y - from[i]) * p);
