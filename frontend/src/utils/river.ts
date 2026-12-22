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
    /** The room its label has at the end: on the band, or under it when the band is a source too thin to write on. */
    label: { top: number; height: number; onBand: boolean };
}

export interface River {
    trunk: { top: number; bottom: number };
    sources: RiverBand[];
    destinations: RiverBand[];
}

/**
 * Both sides are drawn at one scale (pixels per euro), the largest at which the taller side still fits: a destination
 * thinner than its label takes the label's height, so the scale is found by bisection. The two sides must add up to
 * the same amount. Destinations are written next to their band, sources on it: a source thinner than its label
 * (`sourceSlot`) has it underneath, on the plain ground.
 */
export function layoutRiver(sources: readonly RiverNode[], destinations: readonly RiverNode[], height: number, slot: number, gap: number, sourceSlot = slot): River {
    const total = destinations.reduce((sum, d) => sum + d.amount, 0);
    const beside = (size: number) => Math.max(size, slot);
    const under = (size: number) => (size >= sourceSlot ? size : size + sourceSlot);
    const needed = (nodes: readonly RiverNode[], scale: number, room: (size: number) => number) =>
        nodes.reduce((sum, node) => sum + room(node.amount * scale), 0) + gap * Math.max(0, nodes.length - 1);
    const fits = (scale: number) => needed(destinations, scale, beside) <= height && needed(sources, scale, under) <= height;
    let low = 0;
    let high = total > 0 ? height / total : 0;
    for (let i = 0; i < 40; i++) {
        const middle = (low + high) / 2;
        if (fits(middle)) low = middle;
        else high = middle;
    }
    const scale = low;
    const top = (height - total * scale) / 2;

    const place = (nodes: readonly RiverNode[], roomOf: (size: number) => number, isSource: boolean): RiverBand[] => {
        let at = (height - needed(nodes, scale, roomOf)) / 2;
        let onTrunk = top;
        return nodes.map(node => {
            const size = node.amount * scale;
            const room = roomOf(size);
            const labelUnder = isSource && size < sourceSlot;
            const start = labelUnder ? at : at + (room - size) / 2;
            const band: RiverBand = {
                key: node.key,
                trunk: { top: onTrunk, bottom: onTrunk + size },
                end: { top: start, bottom: start + size },
                label: labelUnder ? { top: at + size, height: sourceSlot, onBand: false } : { top: at, height: room, onBand: isSource },
            };
            onTrunk += size;
            at += room + gap;
            return band;
        });
    };
    return { trunk: { top, bottom: top + total * scale }, sources: place(sources, under, true), destinations: place(destinations, beside, false) };
}

/** A band from (x0, a) to (x1, b) with horizontal ends; the first `flat` pixels run straight, under a label. */
export function bandPath(x0: number, a: { top: number; bottom: number }, x1: number, b: { top: number; bottom: number }, flat = 0): string {
    const bend = x0 + flat;
    const middle = (bend + x1) / 2;
    const f = (n: number) => n.toFixed(1);
    return `M${f(x0)} ${f(a.top)}${flat > 0 ? `H${f(bend)}` : ''}C${f(middle)} ${f(a.top)} ${f(middle)} ${f(b.top)} ${f(x1)} ${f(b.top)}V${f(b.bottom)}C${f(middle)} ${f(b.bottom)} ${f(middle)} ${f(a.bottom)} ${f(bend)} ${f(a.bottom)}${flat > 0 ? `H${f(x0)}` : ''}Z`;
}

/** Keeps the largest nodes and adds the rest up in one; nothing is folded when it would only replace one node. */
export function foldSmall(nodes: readonly RiverNode[], keep: number, restKey: string): RiverNode[] {
    if (nodes.length <= keep + 1) return [...nodes];
    const sorted = [...nodes].sort((a, b) => b.amount - a.amount);
    const rest = sorted.slice(keep).reduce((sum, node) => sum + node.amount, 0);
    return [...sorted.slice(0, keep), { key: restKey, amount: rest }];
}
