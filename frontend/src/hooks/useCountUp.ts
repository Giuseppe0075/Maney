import { useEffect, useState } from 'react';
import { useReducedMotion } from '@mantine/hooks';
import { useAmountsHidden } from '../utils/hideAmounts';

/** How long a figure takes to reach its new value. */
export const COUNT_UP_MS = 600;

/** Fast at first, then settling on the value. */
const easeOut = (p: number) => 1 - (1 - p) ** 3;

interface Run {
    from: number;
    to: number;
}

/**
 * The value to show for a figure that counts to its new value when it changes, instead of jumping there. A change in
 * the middle of a count starts the next one from what is on screen. Null, hidden amounts (their codes would change
 * every frame), reduced motion and `active` false show the value as it is.
 */
export function useCountUp<T extends number | null>(target: T, active = true): T {
    const hidden = useAmountsHidden();
    const reduced = useReducedMotion();
    const enabled = active && !hidden && !reduced;
    const [previous, setPrevious] = useState(target);
    const [run, setRun] = useState<Run | null>(null);
    const [frame, setFrame] = useState<number | null>(null);

    // Adjusting state while rendering (not in an effect), so the old value stays on screen until the first frame.
    if (target !== previous) {
        setPrevious(target);
        if (enabled && target !== null && previous !== null) {
            setRun({ from: run ? (frame ?? run.from) : previous, to: target });
        } else {
            setRun(null);
            setFrame(null);
        }
    }

    useEffect(() => {
        if (!run) return;
        let id = 0;
        const start = performance.now();
        const step = (now: number) => {
            const p = Math.min(1, (now - start) / COUNT_UP_MS);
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
