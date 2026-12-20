import { useCountUp } from '../hooks/useCountUp';

/**
 * A figure that counts quickly to its new value when it changes (another year, account or refresh), formatted on
 * every frame. Digits keep their width, so the text around it doesn't shake while it counts.
 */
export function CountUp({
    value,
    format,
    active,
}: {
    value: number | null;
    format: (value: number | null) => string;
    /** False shows the value as it is, e.g. while a pointer moves along a chart. */
    active?: boolean;
}) {
    const shown = useCountUp(value, active);
    return <span style={{ fontVariantNumeric: 'tabular-nums' }}>{format(shown)}</span>;
}
