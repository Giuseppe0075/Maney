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
}

/** A part of a page. No box around it: space and a strong title keep the parts apart. */
export function Section({ title, note, action, children, className, id }: Props) {
    return (
        <section id={id} className={cx('min-w-0', className)}>
            <div className="mb-6">
                <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3">
                    <h2 className="title text-[1.5rem] md:text-[1.75rem]">{title}</h2>
                    {action}
                </div>
                {note && <div className="mt-2 max-w-prose text-[0.9375rem] text-ink-2">{note}</div>}
            </div>
            {children}
        </section>
    );
}

/** A small square of a series' colour next to its name. */
export function Swatch({ color, className }: { color: string; className?: string }) {
    return <span aria-hidden className={cx('inline-block size-2.5 shrink-0 rounded-[3px]', className)} style={{ background: color }} />;
}
