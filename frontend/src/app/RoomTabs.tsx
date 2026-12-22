import { useEffect, useRef } from 'react';
import { motion } from 'motion/react';
import { useTranslation } from 'react-i18next';
import { Link, useLocation, useMatch } from 'react-router-dom';
import { useWaiting } from '../data/queries';
import { cx } from '../ui/cx';
import { useHref } from './useHref';
import { PATHS, PLACES, placeOf, roomOf, type Place } from './paths';

/** The pages of the room, at the top of its stage. An instrument's page has its own way back instead. */
export function RoomTabs() {
    const { t } = useTranslation();
    const hrefOf = useHref();
    const { pathname } = useLocation();
    const { due, imports } = useWaiting();
    const list = useRef<HTMLUListElement>(null);
    const room = roomOf(pathname);
    const current = placeOf(pathname);
    const instrument = useMatch(`${PATHS.invest}/:id`);
    const waiting: Partial<Record<Place, number>> = { recurring: due.length, import: imports.length };

    // On a phone the row scrolls: the current page has to be in sight.
    useEffect(() => {
        const reveal = () => {
            const row = list.current;
            const tab = row?.querySelector<HTMLElement>('[aria-current]')?.parentElement;
            if (row && tab) row.scrollTo({ left: tab.offsetLeft - (row.clientWidth - tab.offsetWidth) / 2 });
        };
        reveal();
        // The names change width when the font arrives, and when a dot joins them.
        void document.fonts.ready.then(reveal);
    }, [current, due.length, imports.length]);

    if (instrument && current === 'invest') return null;
    return (
        <nav aria-label={t(`shell.rooms.${room}`)} className="bg-stage">
            <div className="page max-md:px-0">
                <ul ref={list} className="relative flex [scrollbar-width:none] overflow-x-auto py-1 max-md:px-[calc(clamp(1.125rem,4vw,2.5rem)-0.75rem)] md:-mx-3.5">
                    {PLACES[room].map(place => {
                        const active = place === current;
                        const count = waiting[place] ?? 0;
                        return (
                            <li key={place} className="shrink-0">
                                <Link
                                    to={hrefOf(place)}
                                    viewTransition
                                    aria-current={active ? 'page' : undefined}
                                    className={cx('relative flex h-10 items-center gap-1.5 rounded-full px-3 text-[0.9375rem] md:px-3.5 font-medium transition-colors', active ? 'text-ink' : 'stage-2 hover:bg-ink/8')}
                                >
                                    {active && <motion.span layoutId={`tab-${room}`} transition={{ type: 'spring', stiffness: 480, damping: 40 }} className="stage-fill absolute inset-0 rounded-full" />}
                                    <span className="relative">{t(`shell.places.${place}`)}</span>
                                    {count > 0 && (
                                        <span className="relative size-2 rounded-full bg-out">
                                            <span className="sr-only">{t('shell.waiting', { count })}</span>
                                        </span>
                                    )}
                                </Link>
                            </li>
                        );
                    })}
                </ul>
            </div>
        </nav>
    );
}
