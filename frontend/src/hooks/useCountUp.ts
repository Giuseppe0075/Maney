import { useEffect, useState } from 'react';
import { useReducedMotion } from '@mantine/hooks';
import { useAmountsHidden } from '../utils/hideAmounts';

/** How long a figure takes to reach its new value. */
export const COUNT_UP_MS = 600;

/** A quicker count, for figures that follow a pointer along a chart and must keep up with it. */
export const COUNT_UP_FAST_MS = 200;

/** Fast at first, then settling on the value. */
const easeOut = (p: number) => 1 - (1 - p) ** 3;

export interface CountUpOptions {
    /** False shows the value as it is. */
    active?: boolean;
    /** Money or a quantity, which hidden amounts replace with a code (true); false for percentages and counts. */
    amount?: boolean;
    /** How long the count takes, {@link COUNT_UP_MS} by default. */
    duration?: number;
}

interface Run {
    from: number;
    to: number;
    duration: number;
}

/**
 * The value to show for a figure that counts to its new value when it changes, instead of jumping there. A change in
 * the middle of a count starts the next one from what is on screen. Null, reduced motion and `active` false show the
 * value as it is, and so do amounts while they are hidden (their codes would change every frame); percentages and
 * counts, which stay visible, still count.
 */
export function useCountUp<T extends number | null>(
    target: T,
    { active = true, amount = true, duration = COUNT_UP_MS }: CountUpOptions = {},
): T {
    const hidden = useAmountsHidden();
    const reduced = useReducedMotion();
    const enabled = active && !(amount && hidden) && !reduced;
    const [previous, setPrevious] = useState(target);
    const [run, setRun] = useState<Run | null>(null);
    const [frame, setFrame] = useState<number | null>(null);

    // Adjusting state while rendering (not in an effect), so the old value stays on screen until the first frame.
    if (target !== previous) {
        setPrevious(target);
        if (enabled && target !== null && previous !== null) {
            setRun({ from: run ? (frame ?? run.from) : previous, to: target, duration });
        } else {
            setRun(null);
            setFrame(null);
        }
    }

    useEffect(() => {
        if (!run) return;
        let id = 0;
        // The first frame's timestamp, not performance.now(): a frame's time can be earlier than the effect, which
        // would start the count a little backwards.
        let start: number | null = null;
        const step = (now: number) => {
            start ??= now;
            const p = Math.min(1, (now - start) / run.duration);
            if (p >= 1) {
                setRun(null);
                setFrame(null);
                return;
            }
            setFrame(run.from + (run.to - run.from) * easeOut(p));
            id = requestAnimationFrame(step);
        };
        id = requestAnimationFrame(step);
        return () => cancelAnimationFrame(id);
    }, [run]);

    if (!enabled || !run) return target;
    return (frame ?? run.from) as T;
}
