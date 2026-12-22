import { useState, type FocusEvent, type KeyboardEvent } from 'react';

const ARROWS: Record<string, [number, number]> = { ArrowRight: [1, 0], ArrowLeft: [-1, 0], ArrowDown: [0, 1], ArrowUp: [0, -1] };

/**
 * Makes a grid of buttons a single stop for the Tab key, with the arrows moving inside it (Home and End: the ends of the
 * row). It goes by where the buttons are on screen, so the same code serves a strip, a calendar and a table.
 *
 * @param start  the button Tab lands on until one was visited
 * @param has    whether a visited button is still there
 */
export function useRoving(start: string | undefined, has: (key: string) => boolean) {
    const [visited, setVisited] = useState<string | null>(null);
    const stop = visited !== null && has(visited) ? visited : start;
    return {
        group: {
            onFocus: (event: FocusEvent<HTMLElement>) => {
                const key = (event.target as HTMLElement).dataset.rove;
                if (key) setVisited(key);
            },
            onKeyDown: (event: KeyboardEvent<HTMLElement>) => {
                if (event.metaKey || event.ctrlKey || event.altKey) return;
                const next = neighbour(event.currentTarget, event.target as HTMLElement, event.key);
                if (next === undefined) return;
                event.preventDefault();
                next?.focus();
            },
        },
        item: (key: string) => ({ 'data-rove': key, tabIndex: key === stop ? 0 : -1 }),
    };
}

/** The button the key leads to; null at the edge, undefined when the key is not for moving. */
function neighbour(group: HTMLElement, from: HTMLElement, key: string): HTMLElement | null | undefined {
    const arrow = ARROWS[key];
    if ((!arrow && key !== 'Home' && key !== 'End') || from.dataset.rove === undefined) return undefined;
    const here = centre(from);
    const others = [...group.querySelectorAll<HTMLElement>('[data-rove]:not(:disabled)')].filter(e => e !== from && e.offsetParent !== null).map(e => ({ e, ...centre(e) }));
    const reach = from.offsetHeight / 2;
    const row = others.filter(o => Math.abs(o.y - here.y) < reach).sort((a, b) => a.x - b.x);
    if (key === 'Home') return row[0]?.x < here.x ? row[0].e : null;
    if (key === 'End') return (row.at(-1)?.x ?? 0) > here.x ? row.at(-1)!.e : null;
    const [dx, dy] = arrow;
    if (dx) return (dx > 0 ? row.find(o => o.x > here.x) : row.filter(o => o.x < here.x).at(-1))?.e ?? null;
    const beyond = others.filter(o => (o.y - here.y) * dy >= reach);
    const nearest = Math.min(...beyond.map(o => Math.abs(o.y - here.y)));
    return beyond.filter(o => Math.abs(o.y - here.y) < nearest + 2).sort((a, b) => Math.abs(a.x - here.x) - Math.abs(b.x - here.x))[0]?.e ?? null;
}

function centre(e: HTMLElement) {
    const box = e.getBoundingClientRect();
    return { x: box.left + box.width / 2, y: box.top + box.height / 2 };
}
