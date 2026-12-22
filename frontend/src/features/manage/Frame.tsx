import type { ReactNode } from 'react';
import { NavLink } from 'react-router-dom';
import { IconArrowLeft } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { PATHS } from '../../app/paths';
import { ButtonLink } from '../../ui/Button';
import { cx } from '../../ui/cx';
import { GROUPS, PLACE_ICONS, pathOf, type Place } from './places';

interface Props {
    place: Place;
    title?: string;
    note?: ReactNode;
    /** A figure that sums the page up, shown large next to the title. */
    figure?: ReactNode;
    action?: ReactNode;
    children: ReactNode;
}

/** The frame of a management page: where you are, what it is for, and on a laptop the other places at the side. */
export function Frame({ place, title, note, figure, action, children }: Props) {
    const { t } = useTranslation();
    return (
        <>
            <div className="bg-stage">
                <div className="page pt-4 pb-8 md:pt-8 md:pb-10">
                    <ButtonLink to={PATHS.manage} variant="stage" size="sm" className="lg:hidden">
                        <IconArrowLeft size={16} />
                        {t('shell.rooms.manage')}
                    </ButtonLink>
                    <div className="mt-5 flex flex-wrap items-end justify-between gap-x-10 gap-y-5 lg:mt-0">
                        <div className="min-w-0">
                            <h1 className="title text-3xl md:text-5xl">{title ?? t(`manage.${place}.title`)}</h1>
                            {note && <div className="stage-2 mt-2.5 max-w-prose">{note}</div>}
                        </div>
                        {figure}
                        {action}
                    </div>
                </div>
            </div>
            <div className="page gap-x-14 pt-8 md:pt-12 lg:grid lg:grid-cols-[12.5rem_minmax(0,1fr)]">
                <nav aria-label={t('shell.rooms.manage')} className="max-lg:hidden">
                    <ul className="sticky top-24 grid gap-0.5">
                        {GROUPS.map((group, i) => (
                            <li key={group.key} className={cx(i > 0 && 'mt-3 border-t border-line pt-3')}>
                                {group.places.map(item => {
                                    const Icon = PLACE_ICONS[item];
                                    return (
                                        <NavLink
                                            key={item}
                                            to={pathOf(item)}
                                            viewTransition
                                            className={({ isActive }) => cx('-ml-3 flex h-10 items-center gap-3 rounded-full px-3 text-[0.9375rem] font-medium transition-colors', isActive ? 'bg-ink text-bg' : 'hover:bg-fill')}
                                        >
                                            <Icon size={18} />
                                            {t(`manage.${item}.title`)}
                                        </NavLink>
                                    );
                                })}
                            </li>
                        ))}
                    </ul>
                </nav>
                <div className="min-w-0">{children}</div>
            </div>
        </>
    );
}
