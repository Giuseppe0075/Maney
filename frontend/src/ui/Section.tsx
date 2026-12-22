import type { ReactNode } from 'react';
import { cx } from './cx';

interface Props {
    title: string;
    /** One line that says what the section answers or how it is computed. */
    note?: ReactNode;
    action?: ReactNode;
    children: ReactNode;
    className?: string;
    id?: string;
    /** A white card: around the whole part, or only around its list with the title above. */
    card?: 'all' | 'list';
}

const CARD = 'rounded-[1.75rem] bg-raised shadow-card';

/** A part of a page. Without a card, space and a strong title keep the parts apart. */
export function Section({ title, note, action, children, className, id, card }: Props) {
    return (
        <section id={id} className={cx('min-w-0', card === 'all' && cx(CARD, 'p-5 md:p-8'), className)}>
            <div className={card === 'list' ? 'mb-4' : 'mb-6'}>
                <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3">
                    <h2 className="title text-[1.5rem] md:text-[1.75rem]">{title}</h2>
                    {action}
                </div>
                {note && <div className="mt-2 max-w-prose text-[0.9375rem] text-ink-2">{note}</div>}
            </div>
            {card === 'list' ? <div className={cx(CARD, 'p-2 md:p-3')}>{children}</div> : children}
        </section>
    );
}

/** A small square of a series' colour next to its name. */
export function Swatch({ color, className }: { color: string; className?: string }) {
    return <span aria-hidden className={cx('inline-block size-2.5 shrink-0 rounded-[3px]', className)} style={{ background: color }} />;
}
