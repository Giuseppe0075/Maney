import { useCallback, useEffect, useMemo, useState } from 'react';
import { monthTicks } from '../utils/reports';

/** Room one month label needs on the x axis ("set 26*" plus a gap), in px. */
const LABEL_WIDTH = 56;
/** The y axis takes this much of the chart's width (see moneyAxis). */
const Y_AXIS_WIDTH = 72;

/**
 * The width of the element `ref` is put on, kept up to date. A callback ref, so it also works for an element that
 * mounts after the component (a chart shown once its data arrives).
 */
export function useElementWidth() {
    const [element, setElement] = useState<HTMLElement | null>(null);
    const [width, setWidth] = useState(0);
    useEffect(() => {
        if (!element) return;
        const observer = new ResizeObserver(entries => setWidth(entries[0]?.contentRect.width ?? 0));
        observer.observe(element);
        return () => observer.disconnect();
    }, [element]);
    const ref = useCallback((node: HTMLElement | null) => {
        setElement(node);
        // Measure now too: the observer's first callback waits for a rendered frame (never, in a background tab).
        if (node) setWidth(node.getBoundingClientRect().width);
    }, []);
    return { ref, width };
}

/**
 * X-axis props for a month chart: as many labels as its measured width fits, chosen by monthTicks (every Nth month back
 * from the last). Every category keeps its tick slot (interval 0, so Recharts hides none on its own); the months not
 * chosen get an empty label. Put `ref` on the chart's wrapper and pass `xAxisProps` to the chart.
 */
export function useMonthAxis(labels: readonly string[]) {
    const { ref, width } = useElementWidth();
    // Before the first measure, a phone's worth: better too few labels for a frame than overlapping ones.
    const maxTicks = Math.floor(((width || 320) - Y_AXIS_WIDTH) / LABEL_WIDTH);
    const key = labels.join('|');
    const xAxisProps = useMemo(() => {
        const shown = new Set(monthTicks(key.split('|'), maxTicks));
        return { interval: 0 as const, tickFormatter: (value: string) => (shown.has(value) ? value : '') };
    }, [key, maxTicks]);
    return { ref, xAxisProps };
}
