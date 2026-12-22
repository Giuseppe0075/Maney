import { cx } from './cx';

const DIGITS = '0123456789';

/**
 * A formatted figure whose digits roll to their new value. The text comes ready from `useFormat`, so hidden amounts
 * (letters) simply swap. Digits are keyed from the right: the units stay the units when the figure gets longer.
 */
export function Rolling({ text, className, smallCents }: { text: string; className?: string; smallCents?: boolean }) {
    const chars = [...text];
    // "17.340" + ",57 €" in both locales; an amount without cents, or hidden, stays in one piece.
    const cents = smallCents ? (/^(.*\d)[.,]\d{2}\D*$/.exec(text)?.[1].length ?? chars.length) : chars.length;
    return (
        <span className={cx('rolling', className)}>
            <span className="sr-only">{text}</span>
            <span aria-hidden className="inline-flex items-baseline">
                {chars.slice(0, cents).map((char, index) => (
                    <Char key={keyOf(char, chars.length - index)} char={char} />
                ))}
                {cents < chars.length && (
                    <span className="rolling-cents inline-flex">
                        {chars.slice(cents).map((char, index) => (
                            <Char key={keyOf(char, chars.length - cents - index)} char={char} />
                        ))}
                    </span>
                )}
            </span>
        </span>
    );
}

const keyOf = (char: string, place: number) => (DIGITS.includes(char) ? `${place}` : `${place}${char}`);

function Char({ char }: { char: string }) {
    const digit = DIGITS.indexOf(char);
    if (digit < 0) return <span>{char}</span>;
    return (
        <span className="rolling-digit">
            <b>{char}</b>
            <span style={{ transform: `translateY(${digit * -10}%)` }}>
                {[...DIGITS].map(d => (
                    <span key={d}>{d}</span>
                ))}
            </span>
        </span>
    );
}
