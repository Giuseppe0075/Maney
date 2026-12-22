import { Suspense, useCallback, useEffect, useMemo, useState, useSyncExternalStore } from 'react';
import { useQuery } from '@tanstack/react-query';
import { motion } from 'motion/react';
import { Link, Navigate, Outlet, ScrollRestoration, useLocation, useNavigate } from 'react-router-dom';
import {
    IconArrowsLeftRight,
    IconChartLine,
    IconEye,
    IconEyeOff,
    IconPlus,
    IconSearch,
    IconSettings,
    IconStack2,
    IconWifiOff,
} from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { authApi } from '../api/auth';
import { ApiError } from '../api/client';
import { queryClient, setUnauthorizedHandler } from '../data/client';
import { useWaiting } from '../data/queries';
import { SessionContext, useSession, type Session } from '../data/session';
import { Composer } from '../features/Composer';
import { Palette } from '../features/Palette';
import { monthOf, today } from '../utils/format';
import { setAmountsHidden, useAmountsHidden } from '../utils/hideAmounts';
import { claimBrowser, forgetAddress, rememberAddress } from '../utils/lastView';
import { Button, IconButton } from '../ui/Button';
import { cx } from '../ui/cx';
import { LoadError, Skeleton } from '../ui/States';
import { toast } from '../ui/toast';
import { ComposeContext, useCompose, type Compose, type Draft } from './compose';
import { PATHS, ROOMS, roomOf, type Room } from './paths';
import { RoomTabs } from './RoomTabs';
import { useHref } from './useHref';
import { useRoom } from './useRoom';

const ICONS: Record<(typeof ROOMS)[number], typeof IconPlus> = {
    worth: IconStack2,
    flows: IconArrowsLeftRight,
    invest: IconChartLine,
};

/** The authenticated part of the app: checks the session, then shows the bar (or the phone's dock) around the page. */
export function Shell() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const location = useLocation();
    const { data: user, error, refetch } = useQuery({ queryKey: ['me'], queryFn: authApi.me, staleTime: Infinity });

    useEffect(() => {
        setUnauthorizedHandler(() => {
            queryClient.clear();
            navigate('/login');
        });
    }, [navigate]);

    const logout = useCallback(async () => {
        try {
            await authApi.logout();
        } catch (err) {
            // Already logged out: the login page is right anyway. Anything else: the session may still be alive, so stay.
            if (!(err instanceof ApiError && err.isUnauthorized)) {
                toast({ kind: 'error', title: t('errors.logout'), message: err instanceof ApiError ? err.message : t('errors.network') });
                return;
            }
        }
        forgetAddress();
        navigate('/login');
        queryClient.clear();
    }, [navigate, t]);

    const session = useMemo<Session | null>(() => (user ? { user, logout } : null), [user, logout]);

    if (error instanceof ApiError && error.isUnauthorized) {
        return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
    }
    if (error && !user) {
        return (
            <div className="mx-auto grid min-h-dvh max-w-md place-content-center p-5">
                <LoadError message={error instanceof ApiError ? error.message : t('errors.network')} onRetry={() => void refetch()} />
            </div>
        );
    }
    if (!session) return <div className="min-h-dvh bg-stage" role="status" aria-label={t('common.loading')} />;
    return (
        <SessionContext.Provider value={session}>
            <Frame />
        </SessionContext.Provider>
    );
}

function Frame() {
    const { t } = useTranslation();
    const { pathname, search } = useLocation();
    const room = roomOf(pathname);
    useRoom(room);
    const { user } = useSession();
    useEffect(() => {
        claimBrowser(user.id);
    }, [user.id]);
    useEffect(() => rememberAddress(pathname, search, monthOf(today())), [pathname, search]);
    // The key makes every opening a new form, also with the sheet still closing.
    const [draft, setDraft] = useState<{ key: number; value: Draft } | null>(null);
    const [composing, setComposing] = useState(false);
    const [searching, setSearching] = useState(false);

    const compose = useMemo<Compose>(
        () => ({
            open: value => {
                setDraft(last => ({ key: (last?.key ?? 0) + 1, value: value ?? { type: 'movement' } }));
                setComposing(true);
            },
            palette: () => setSearching(true),
        }),
        [],
    );

    useEffect(() => {
        const onKey = (event: KeyboardEvent) => {
            if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
                event.preventDefault();
                compose.palette();
                return;
            }
            const target = event.target as HTMLElement;
            const typing = target.closest('input, textarea, select, [contenteditable], [role="dialog"], [role="alertdialog"], [role="listbox"], [role="menu"]');
            if (typing || event.metaKey || event.ctrlKey || event.altKey || event.defaultPrevented) return;
            if (event.key === 'n') {
                event.preventDefault();
                compose.open();
            } else if (event.key === '/') {
                event.preventDefault();
                compose.palette();
            }
        };
        window.addEventListener('keydown', onKey);
        return () => window.removeEventListener('keydown', onKey);
    }, [compose]);

    return (
        <ComposeContext.Provider value={compose}>
            <a href="#content" className="sr-only focus:not-sr-only focus:fixed focus:top-3 focus:left-3 focus:z-90 focus:rounded-full focus:bg-ink focus:px-5 focus:py-3 focus:text-bg">
                {t('shell.skip')}
            </a>
            <TopBar room={room} />
            <main id="content" className="pb-32 md:pb-20">
                <Offline />
                <RoomTabs />
                <Suspense fallback={<PageFallback />}>
                    <Outlet />
                </Suspense>
            </main>
            <Dock room={room} />
            {draft && <Composer key={draft.key} draft={draft.value} open={composing} onClose={() => setComposing(false)} />}
            <Palette open={searching} onClose={() => setSearching(false)} />
            <ScrollRestoration />
        </ComposeContext.Provider>
    );
}

function PageFallback() {
    return (
        <div className="bg-stage">
            <div className="page h-[30rem] pt-10">
                <Skeleton className="h-16 w-72" />
            </div>
        </div>
    );
}

function HideAmounts() {
    const { t } = useTranslation();
    const hidden = useAmountsHidden();
    return (
        <IconButton variant="stage" className="size-11" label={t(hidden ? 'hideAmounts.show' : 'hideAmounts.hide')} aria-pressed={hidden} onClick={() => setAmountsHidden(!hidden)}>
            {hidden ? <IconEyeOff size={19} /> : <IconEye size={19} />}
        </IconButton>
    );
}

/** Something waits for a decision: a payment due or a bank statement to review. */
function WaitingDot({ className }: { className: string }) {
    const { t } = useTranslation();
    const { count } = useWaiting();
    if (count === 0) return null;
    return (
        <span className={cx('size-2 rounded-full bg-out', className)}>
            <span className="sr-only">{t('shell.waiting', { count })}</span>
        </span>
    );
}

/** Sits on the stage, in its colour, and stays at the top while the page scrolls. */
function TopBar({ room }: { room: Room }) {
    const { t } = useTranslation();
    const hrefOf = useHref();
    const compose = useCompose();
    return (
        <header className="app-bar sticky top-0 z-40 bg-stage pt-[env(safe-area-inset-top)]">
            <div className="page flex h-16 items-center gap-3 md:h-18">
                <Link to="/" viewTransition className="display text-[1.375rem]" aria-label="Maney">
                    maney
                </Link>
                <nav aria-label={t('nav.mainNav')} className="mx-auto hidden md:block">
                    <ul className="flex">
                        {ROOMS.map(item => {
                            const active = item === room;
                            return (
                                <li key={item}>
                                    <Link
                                        to={hrefOf(item)}
                                        viewTransition
                                        aria-current={active ? 'page' : undefined}
                                        className={cx('relative flex h-11 items-center rounded-full px-5 text-[0.9375rem] font-semibold transition-colors', active ? 'text-stage' : 'hover:bg-ink/8')}
                                    >
                                        {active && <motion.span layoutId="room" transition={{ type: 'spring', stiffness: 480, damping: 40 }} className="absolute inset-0 rounded-full bg-ink" />}
                                        <span className="relative">{t(`shell.rooms.${item}`)}</span>
                                        {item === 'flows' && <WaitingDot className="absolute top-2 right-2.5" />}
                                    </Link>
                                </li>
                            );
                        })}
                    </ul>
                </nav>
                <div className="ml-auto flex items-center gap-2 md:ml-0">
                    <IconButton variant="stage" className="size-11" label={t('shell.search')} aria-keyshortcuts="Meta+K /" onClick={compose.palette}>
                        <IconSearch size={19} />
                    </IconButton>
                    <HideAmounts />
                    <Link
                        to={PATHS.settings}
                        viewTransition
                        aria-label={t('shell.places.settings')}
                        title={t('shell.places.settings')}
                        aria-current={room === 'settings' ? 'page' : undefined}
                        className={cx('grid size-11 shrink-0 place-items-center rounded-full transition-colors', room === 'settings' ? 'bg-ink text-stage' : 'stage-fill')}
                    >
                        <IconSettings size={19} />
                    </Link>
                    <Button variant="solid" className="max-md:hidden" aria-keyshortcuts="n" onClick={() => compose.open()}>
                        <IconPlus size={18} />
                        {t('quickAdd.button')}
                    </Button>
                </div>
            </div>
        </header>
    );
}

/** The phone's navigation: the three rooms and, under the thumb, the thing done most often. */
function Dock({ room }: { room: Room }) {
    const { t } = useTranslation();
    const hrefOf = useHref();
    const compose = useCompose();
    const item = (to: (typeof ROOMS)[number]) => {
        const Icon = ICONS[to];
        const active = to === room;
        return (
            <Link
                key={to}
                to={hrefOf(to)}
                viewTransition
                aria-current={active ? 'page' : undefined}
                className={cx('narrow relative flex h-14 flex-1 flex-col items-center justify-center gap-1 rounded-2xl text-[0.6875rem] font-semibold', active ? 'text-ink' : 'text-ink-2')}
            >
                <Icon size={22} stroke={active ? 2.4 : 1.7} />
                <span className="leading-none">{t(`shell.dock.${to}`)}</span>
                {to === 'flows' && <WaitingDot className="absolute top-2 left-[calc(50%+0.625rem)]" />}
            </Link>
        );
    };
    return (
        <nav
            aria-label={t('nav.mainNav')}
            className="app-dock fixed inset-x-3 bottom-[calc(0.75rem+env(safe-area-inset-bottom))] z-40 mx-auto flex max-w-md items-center rounded-3xl border border-line bg-raised px-1.5 py-1 shadow-float md:hidden"
        >
            {ROOMS.map(item)}
            <button type="button" aria-label={t('quickAdd.button')} onClick={() => compose.open()} className="mx-1 grid size-13 shrink-0 place-items-center rounded-2xl bg-ink text-bg transition-transform active:scale-95">
                <IconPlus size={26} />
            </button>
        </nav>
    );
}

const subscribeOnline = (listener: () => void) => {
    window.addEventListener('online', listener);
    window.addEventListener('offline', listener);
    return () => {
        window.removeEventListener('online', listener);
        window.removeEventListener('offline', listener);
    };
};

/** The app opens offline, the data doesn't: say so instead of showing old or failing figures silently. */
function Offline() {
    const { t } = useTranslation();
    const online = useSyncExternalStore(subscribeOnline, () => navigator.onLine);
    if (online) return null;
    return (
        <div role="status" className="bg-ink text-bg">
            <p className="page flex items-center gap-2.5 py-2.5 text-sm">
                <IconWifiOff size={18} className="shrink-0" />
                <span>
                    <b>{t('app.offline')}.</b> {t('app.offlineDetail')}
                </span>
            </p>
        </div>
    );
}
