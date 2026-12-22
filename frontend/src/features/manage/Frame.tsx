import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import type { Place } from '../../app/paths';

interface Props {
    place: Exclude<Place, 'worth' | 'flows' | 'invest'>;
    title?: string;
    note?: ReactNode;
    /** A figure that sums the page up, shown large next to the title. */
    figure?: ReactNode;
    action?: ReactNode;
    children: ReactNode;
}

/** The frame of a page where something is set up: its name on the stage of the room it belongs to, then the content. */
export function Frame({ place, title, note, figure, action, children }: Props) {
    const { t } = useTranslation();
    return (
        <>
            <div className="bg-stage">
                <div className="page flex flex-wrap items-end justify-between gap-x-10 gap-y-5 pt-5 pb-8 md:pt-8 md:pb-10">
                    <div className="min-w-0">
                        <h1 className="title text-3xl md:text-5xl">{title ?? t(`manage.${place}.title`)}</h1>
                        {note && <div className="stage-2 mt-2.5 max-w-prose">{note}</div>}
                    </div>
                    {figure}
                    {action}
                </div>
            </div>
            <div className="page pt-8 md:pt-12">{children}</div>
        </>
    );
}
