import { line, curveMonotoneX } from 'd3-shape';

/** A word-sized line without axes: the shape of a series, its last point marked. */
export function Spark({ values, color = 'var(--ink-2)', width = 84, height = 26, zero = true }: { values: readonly number[]; color?: string; width?: number; height?: number; zero?: boolean }) {
    if (values.length < 2) return <span style={{ width, height }} />;
    const low = zero ? Math.min(0, ...values) : Math.min(...values);
    const high = Math.max(...values);
    const span = high - low || 1;
    const x = (i: number) => 3 + (i / (values.length - 1)) * (width - 6);
    const y = (v: number) => height - 3 - ((v - low) / span) * (height - 6);
    const last = values.length - 1;
    return (
        <svg width={width} height={height} aria-hidden className="block shrink-0">
            <path d={line<number>((_, i) => x(i), y).curve(curveMonotoneX)([...values]) ?? ''} fill="none" stroke={color} strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" />
            <circle cx={x(last)} cy={y(values[last])} r={2.75} fill={color} />
        </svg>
    );
}
