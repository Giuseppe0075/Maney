import { useRef, type KeyboardEvent, type PointerEvent } from 'react';

interface Options {
    /** The x of every point, in pixels from the chart's left edge, ascending. */
    xs: readonly number[];
    /** The point being read, or null when nothing is. */
    index: number | null;
    onIndex: (index: number | null) => void;
    /** Enter, click or tap on a point. */
    onPick?: (index: number) => void;
    /** What a point says, for screen readers. */
    valueText: (index: number) => string;
    label: string;
    /** Dragging across selects a stretch: called while dragging, and with null when it ends too close to where it began. */
    onDrag?: (range: [number, number] | null) => void;
}

const nearest = (xs: readonly number[], x: number) => {
    let best = 0;
    for (let i = 1; i < xs.length; i++) if (Math.abs(xs[i] - x) < Math.abs(xs[best] - x)) best = i;
    return best;
};

/** Pixels a press may move and still be a click. */
const CLICK_SLOP = 6;

/**
 * Reading a chart point by point: with the pointer, with a finger moved sideways (the page still scrolls up and down) or
 * with the arrow keys. The chart is a slider to assistive technology, so its figures are read out one at a time.
 */
export function useScrub({ xs, index, onIndex, onPick, valueText, label, onDrag }: Options) {
    const press = useRef<{ x: number; index: number; moved: boolean } | null>(null);
    const at = (event: PointerEvent<Element>) => nearest(xs, event.clientX - event.currentTarget.getBoundingClientRect().left);
    const last = xs.length - 1;
    const current = index ?? last;
    return {
        role: 'slider',
        tabIndex: 0,
        'aria-label': label,
        'aria-valuemin': 0,
        'aria-valuemax': Math.max(0, last),
        'aria-valuenow': Math.max(0, current),
        'aria-valuetext': last >= 0 ? valueText(current) : undefined,
        style: { touchAction: 'pan-y' as const },
        onPointerDown: (event: PointerEvent<Element>) => {
            if (event.button !== 0 || xs.length === 0) return;
            press.current = { x: event.clientX, index: at(event), moved: false };
            onIndex(at(event));
        },
        onPointerMove: (event: PointerEvent<Element>) => {
            if (xs.length === 0) return;
            const i = at(event);
            onIndex(i);
            const from = press.current;
            if (from && Math.abs(event.clientX - from.x) > CLICK_SLOP) from.moved = true;
            if (from?.moved && onDrag && event.pointerType === 'mouse') onDrag(i === from.index ? null : [Math.min(i, from.index), Math.max(i, from.index)]);
        },
        onPointerUp: (event: PointerEvent<Element>) => {
            const from = press.current;
            press.current = null;
            if (from && !from.moved) onPick?.(at(event));
            if (event.pointerType !== 'mouse') onIndex(null);
        },
        onPointerCancel: () => {
            press.current = null;
            onIndex(null);
        },
        onPointerLeave: () => {
            press.current = null;
            onIndex(null);
        },
        onBlur: () => onIndex(null),
        onKeyDown: (event: KeyboardEvent<Element>) => {
            const step = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1, PageDown: -12, PageUp: 12, Home: -Infinity, End: Infinity }[event.key];
            if (step !== undefined && xs.length > 0) {
                event.preventDefault();
                onIndex(Math.max(0, Math.min(last, current + step)));
            } else if (event.key === 'Enter' || event.key === ' ') {
                event.preventDefault();
                if (last >= 0) onPick?.(current);
            } else if (event.key === 'Escape') onIndex(null);
        },
    };
}
