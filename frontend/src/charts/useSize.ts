import { useCallback, useState } from 'react';

/** The width of an element, kept up to date; 0 before the first measure. Put the ref on the element that sizes the chart. */
export function useWidth(): [(node: HTMLElement | null) => (() => void) | undefined, number] {
    const [width, setWidth] = useState(0);
    const ref = useCallback((node: HTMLElement | null) => {
        if (!node) return;
        const measure = () => setWidth(Math.round(node.getBoundingClientRect().width));
        measure();
        const observer = new ResizeObserver(measure);
        observer.observe(node);
        return () => observer.disconnect();
    }, []);
    return [ref, width];
}
