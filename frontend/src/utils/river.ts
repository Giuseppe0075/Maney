/** The geometry of the river: sources on the left, one trunk, destinations on the right. Pure, in pixels. */

export interface RiverNode {
    key: string;
    amount: number;
}

export interface RiverBand {
    key: string;
    /** On the trunk. */
    trunk: { top: number; bottom: number };
    /** At the band's own end. */
    end: { top: number; bottom: number };
    /** The room its label has at the end: at least `slot` high, centred on the band. */
    label: { top: number; height: number };
}

export interface River {
    trunk: { top: number; bottom: number };
    sources: RiverBand[];
    destinations: RiverBand[];
}

/**
 * Both sides are drawn at one scale (pixels per euro), the largest at which the taller side still fits: a destination
 * thinner than its label takes the label's height, so the scale is found by bisection. The two sides must add up to
 * the same amount.
 */
export function layoutRiver(sources: readonly RiverNode[], destinations: readonly RiverNode[], height: number, slot: number, gap: number): River {
    const total = destinations.reduce((sum, d) => sum + d.amount, 0);
    const needed = (nodes: readonly RiverNode[], scale: number) =>
        nodes.reduce((sum, node) => sum + Math.max(node.amount * scale, slot), 0) + gap * Math.max(0, nodes.length - 1);
    const fits = (scale: number) => needed(destinations, scale) <= height && needed(sources, scale) <= height;
    let low = 0;
    let high = total > 0 ? height / total : 0;
    for (let i = 0; i < 40; i++) {
        const middle = (low + high) / 2;
        if (fits(middle)) low = middle;
        else high = middle;
    }
    const scale = low;
    const top = (height - total * scale) / 2;

    const place = (nodes: readonly RiverNode[]): RiverBand[] => {
        let at = (height - needed(nodes, scale)) / 2;
        let onTrunk = top;
        return nodes.map(node => {
            const size = node.amount * scale;
            const room = Math.max(size, slot);
            const band: RiverBand = {
                key: node.key,
                trunk: { top: onTrunk, bottom: onTrunk + size },
                end: { top: at + (room - size) / 2, bottom: at + (room + size) / 2 },
                label: { top: at, height: room },
            };
            onTrunk += size;
            at += room + gap;
            return band;
        });
    };
    return { trunk: { top, bottom: top + total * scale }, sources: place(sources), destinations: place(destinations) };
}

/** A band from (x0, a) to (x1, b) with horizontal ends. */
export function bandPath(x0: number, a: { top: number; bottom: number }, x1: number, b: { top: number; bottom: number }): string {
    const middle = (x0 + x1) / 2;
    const f = (n: number) => n.toFixed(1);
    return `M${f(x0)} ${f(a.top)}C${f(middle)} ${f(a.top)} ${f(middle)} ${f(b.top)} ${f(x1)} ${f(b.top)}V${f(b.bottom)}C${f(middle)} ${f(b.bottom)} ${f(middle)} ${f(a.bottom)} ${f(x0)} ${f(a.bottom)}Z`;
}

/** Keeps the largest nodes and adds the rest up in one; nothing is folded when it would only replace one node. */
export function foldSmall(nodes: readonly RiverNode[], keep: number, restKey: string): RiverNode[] {
    if (nodes.length <= keep + 1) return [...nodes];
    const sorted = [...nodes].sort((a, b) => b.amount - a.amount);
    const rest = sorted.slice(keep).reduce((sum, node) => sum + node.amount, 0);
    return [...sorted.slice(0, keep), { key: restKey, amount: rest }];
}
