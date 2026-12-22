import { cx } from './cx';

const DIGITS = '0123456789';

/**
 * A formatted figure whose digits roll to their new value. The text comes ready from `useFormat`, so hidden amounts
 * (letters) simply swap. Digits are keyed from the right: the units stay the units when the figure gets longer.
 */
export function Rolling({ text, className }: { text: string; className?: string }) {
    const chars = [...text];
    return (
        <span className={cx('rolling', className)}>
            <span className="sr-only">{text}</span>
            <span aria-hidden className="inline-flex">
                {chars.map((char, index) => {
                    const place = chars.length - index;
                    const digit = DIGITS.indexOf(char);
                    if (digit < 0) return <span key={`${place}${char}`}>{char}</span>;
                    return (
                        <span key={place} className="rolling-digit">
                            <b>{char}</b>
                            <span style={{ transform: `translateY(${digit * -10}%)` }}>
                                {[...DIGITS].map(d => (
                                    <span key={d}>{d}</span>
                                ))}
                            </span>
                        </span>
                    );
                })}
            </span>
        </span>
    );
}
