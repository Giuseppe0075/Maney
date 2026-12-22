import { useId } from 'react';

interface Props {
    /** The filled shape under the line, ready as a path. */
    area: string;
    /** Where the last point is, and how far the light goes on past it before it is gone. */
    end: { x: number; y: number };
    reach: number;
    height: number;
}

/** The light under a line: strongest at the top of the chart, gone at the bottom, and fading out past the last point. */
export function Glow({ area, end, reach, height }: Props) {
    const id = useId();
    return (
        <g aria-hidden>
            <defs>
                <linearGradient id={`${id}down`} gradientUnits="userSpaceOnUse" x1={0} y1={0} x2={0} y2={height}>
                    <stop offset={0} stopColor="var(--sun)" stopOpacity="var(--glow-top)" />
                    <stop offset={0.5} stopColor="var(--sun)" stopOpacity="var(--glow-mid)" />
                    <stop offset={1} stopColor="var(--sun)" stopOpacity={0} />
                </linearGradient>
                <linearGradient id={`${id}across`} gradientUnits="userSpaceOnUse" x1={end.x} y1={0} x2={end.x + reach} y2={0}>
                    <stop offset={0} stopColor="#fff" />
                    <stop offset={1} stopColor="#fff" stopOpacity={0} />
                </linearGradient>
                <mask id={`${id}fade`} maskUnits="userSpaceOnUse" x={0} y={0} width={end.x + reach} height={height}>
                    <rect width={end.x + reach} height={height} fill={`url(#${id}across)`} />
                </mask>
            </defs>
            {/* One path, so no seam shows where the last point is. */}
            <path d={`${area}M${end.x},${end.y}h${reach}V${height}h${-reach}Z`} fill={`url(#${id}down)`} mask={`url(#${id}fade)`} />
        </g>
    );
}

/** The point being read, or the last one: a bright knob that grows a halo while it is read. */
export function Knob({ x, y, reading }: { x: number; y: number; reading: boolean }) {
    return (
        <g aria-hidden>
            <circle cx={x} cy={y} r={reading ? 18 : 0} fill="var(--sun)" fillOpacity={0.4} className="transition-[r] duration-300" />
            <circle cx={x} cy={y} r={reading ? 9 : 7} fill="var(--sun)" stroke="var(--ink)" strokeWidth={4} className="transition-[r] duration-300" />
        </g>
    );
}
