import { useCountUp, type CountUpOptions } from '../hooks/useCountUp';

/**
 * A figure that counts quickly to its new value when it changes (another year, account or refresh), formatted on
 * every frame. Digits keep their width, so the text around it doesn't shake while it counts.
 */
export function CountUp({
    value,
    format,
    ...options
}: {
    value: number | null;
    format: (value: number | null) => string;
} & CountUpOptions) {
    const shown = useCountUp(value, options);
    return <span style={{ fontVariantNumeric: 'tabular-nums' }}>{format(shown)}</span>;
}
