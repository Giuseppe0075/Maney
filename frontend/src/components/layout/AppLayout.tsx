import { Suspense, useCallback, useEffect, useMemo, useState } from 'react';
import { Link, Navigate, Outlet, useLocation, useNavigate } from 'react-router-dom';
import {
    ActionIcon,
    Affix,
    AppShell,
    Box,
    Button,
    Center,
    Divider,
    Group,
    NavLink,
    ScrollArea,
    Stack,
    Text,
    ThemeIcon,
    UnstyledButton,
} from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconLogout, IconPlus } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { authApi } from '../../api/auth';
import { ApiError } from '../../api/client';
import { AuthContext, useAuth, type AuthContextValue } from '../../context/auth';
import { useQuickAdd } from '../../context/quickAdd';
import type { User } from '../../types/auth';
import { ErrorAlert, LoadingState } from '../states';
import { QuickAddProvider } from '../quickadd/QuickAddProvider';
import { DataProvider } from './DataProvider';
import { HeaderControls } from './HeaderControls';
import { NAVBAR_MAIN, NAVBAR_MORE, PATHS, TAB_ITEMS, isActive, type NavItem } from './nav';
import { OfflineBanner } from './OfflineBanner';

const HEADER_HEIGHT = 56;
const TAB_BAR_HEIGHT = 64;

type Session =
    | { status: 'loading' }
    | { status: 'ready'; user: User }
    | { status: 'anonymous' }
    /** message: the server's, or null when it couldn't be reached. */
    | { status: 'error'; message: string | null };

/**
 * The authenticated part of the app: checks the session (401 → login), then shows the shell with the navbar on desktop,
 * the tab bar on mobile and the quick-add button.
 */
export function AppLayout() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const location = useLocation();
    const [session, setSession] = useState<Session>({ status: 'loading' });
    const [attempt, setAttempt] = useState(0);

    useEffect(() => {
        let cancelled = false;
        authApi.me().then(
            user => !cancelled && setSession({ status: 'ready', user }),
            err => {
                if (cancelled) return;
                if (err instanceof ApiError && err.isUnauthorized) setSession({ status: 'anonymous' });
                else setSession({ status: 'error', message: err instanceof ApiError ? err.message : null });
            },
        );
        return () => {
            cancelled = true;
        };
    }, [attempt]);

    const logout = useCallback(async () => {
        try {
            await authApi.logout();
        } catch (err) {
            // Already logged out: the login page is right anyway. Anything else (offline): the session may still be
            // alive on the server, so say so and stay.
            if (!(err instanceof ApiError && err.isUnauthorized)) {
                notifications.show({
                    color: 'red',
                    title: t('errors.logout'),
                    message: err instanceof ApiError ? err.message : t('errors.network'),
                });
                return;
            }
        }
        navigate('/login');
    }, [navigate, t]);

    const auth = useMemo<AuthContextValue | null>(
        () => (session.status === 'ready' ? { user: session.user, logout } : null),
        [session, logout],
    );

    if (session.status === 'anonymous') return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
    if (session.status === 'error') {
        return (
            <Center mih="100dvh" p="md">
                <Box maw={420} w="100%">
                    <ErrorAlert
                        message={session.message ?? t('errors.network')}
                        onRetry={() => {
                            setSession({ status: 'loading' });
                            setAttempt(a => a + 1);
                        }}
                    />
                </Box>
            </Center>
        );
    }
    if (!auth) {
        return (
            <Center mih="100dvh">
                <LoadingState />
            </Center>
        );
    }

    return (
        <AuthContext.Provider value={auth}>
            <DataProvider>
                <QuickAddProvider>
                    <Shell />
                </QuickAddProvider>
            </DataProvider>
        </AuthContext.Provider>
    );
}

function Logo() {
    return (
        <UnstyledButton component={Link} to={PATHS.dashboard} aria-label="Maney">
            <Group gap="xs" wrap="nowrap">
                <ThemeIcon size={30} radius="md" aria-hidden>
                    <Text fw={800} size="lg" c="white">
                        M
                    </Text>
                </ThemeIcon>
                <Text fw={700} size="lg" aria-hidden>
                    Maney
                </Text>
            </Group>
        </UnstyledButton>
    );
}

function NavbarLinks({ items, pathname }: { items: NavItem[]; pathname: string }) {
    const { t } = useTranslation();
    return items.map(item => {
        const active = isActive(item, pathname);
        return (
            <NavLink
                key={item.key}
                component={Link}
                to={item.path}
                label={t(`nav.${item.key}`)}
                leftSection={<item.icon size={20} stroke={1.6} />}
                active={active}
                aria-current={active ? 'page' : undefined}
                variant="light"
                style={{ borderRadius: 'var(--mantine-radius-md)' }}
            />
        );
    });
}

function TabBar({ pathname }: { pathname: string }) {
    const { t } = useTranslation();
    return (
        <Group grow gap={0} h={TAB_BAR_HEIGHT} wrap="nowrap" component="nav" aria-label={t('nav.mainNav')}>
            {TAB_ITEMS.map(item => {
                const active = isActive(item, pathname);
                return (
                    <UnstyledButton
                        key={item.key}
                        component={Link}
                        to={item.path}
                        aria-current={active ? 'page' : undefined}
                        h="100%"
                        c={active ? 'var(--mantine-primary-color-filled)' : 'dimmed'}
                    >
                        <Stack gap={2} align="center" justify="center" h="100%">
                            <item.icon size={24} stroke={active ? 2.2 : 1.6} />
                            <Text fz={11} fw={active ? 700 : 500} lh={1} maw="100%" px={2} truncate>
                                {t(`nav.tabs.${item.key}`)}
                            </Text>
                        </Stack>
                    </UnstyledButton>
                );
            })}
        </Group>
    );
}

/**
 * The phone's floating + hides while the page scrolls down (so it never sits on a button the user is reaching for) and
 * comes back when it scrolls up or reaches the top.
 */
function useFabVisible(): boolean {
    const [visible, setVisible] = useState(true);
    useEffect(() => {
        let last = window.scrollY;
        const onScroll = () => {
            const y = window.scrollY;
            if (Math.abs(y - last) < 8) return;
            setVisible(y < last || y < 80);
            last = y;
        };
        window.addEventListener('scroll', onScroll, { passive: true });
        return () => window.removeEventListener('scroll', onScroll);
    }, []);
    return visible;
}

function Shell() {
    const { t } = useTranslation();
    const { pathname } = useLocation();
    const quickAdd = useQuickAdd();
    const { logout } = useAuth();
    const fabVisible = useFabVisible();

    return (
        <AppShell
            header={{ height: `calc(${HEADER_HEIGHT}px + env(safe-area-inset-top))` }}
            navbar={{ width: 240, breakpoint: 'sm', collapsed: { mobile: true } }}
            footer={{ height: { base: `calc(${TAB_BAR_HEIGHT}px + env(safe-area-inset-bottom))`, sm: 0 } }}
            padding="md"
        >
            <AppShell.Header style={{ paddingTop: 'env(safe-area-inset-top)' }}>
                <Group h={HEADER_HEIGHT} px="md" justify="space-between" wrap="nowrap">
                    <Logo />
                    <Group gap="sm" wrap="nowrap">
                        <Button
                            visibleFrom="sm"
                            leftSection={<IconPlus size={18} />}
                            onClick={() => quickAdd.open()}
                            aria-keyshortcuts="n"
                        >
                            {t('quickAdd.button')}
                        </Button>
                        <HeaderControls hideAmounts />
                    </Group>
                </Group>
            </AppShell.Header>

            <AppShell.Navbar p="sm" aria-label={t('nav.mainNav')}>
                <AppShell.Section grow component={ScrollArea}>
                    <Stack gap={2}>
                        <NavbarLinks items={NAVBAR_MAIN} pathname={pathname} />
                        <Divider my="xs" label={t('nav.more')} labelPosition="left" />
                        <NavbarLinks items={NAVBAR_MORE} pathname={pathname} />
                    </Stack>
                </AppShell.Section>
                <AppShell.Section>
                    <NavLink
                        component="button"
                        label={t('nav.logout')}
                        leftSection={<IconLogout size={20} stroke={1.6} />}
                        onClick={() => void logout()}
                        style={{ borderRadius: 'var(--mantine-radius-md)' }}
                    />
                </AppShell.Section>
            </AppShell.Navbar>

            <AppShell.Main>
                <Box maw={1200} mx="auto" pb={{ base: 88, sm: 'md' }}>
                    <OfflineBanner />
                    <Suspense fallback={<LoadingState />}>
                        <Outlet />
                    </Suspense>
                </Box>
            </AppShell.Main>

            <AppShell.Footer hiddenFrom="sm" style={{ paddingBottom: 'env(safe-area-inset-bottom)' }}>
                <TabBar pathname={pathname} />
            </AppShell.Footer>

            <Affix
                hiddenFrom="sm"
                position={{ right: 16, bottom: `calc(${TAB_BAR_HEIGHT + 16}px + env(safe-area-inset-bottom))` }}
                zIndex={150}
            >
                <ActionIcon
                    size={56}
                    radius="xl"
                    variant="filled"
                    aria-label={t('quickAdd.button')}
                    onClick={() => quickAdd.open()}
                    tabIndex={fabVisible ? undefined : -1}
                    aria-hidden={fabVisible ? undefined : true}
                    style={{
                        boxShadow: 'var(--mantine-shadow-lg)',
                        transform: fabVisible ? 'none' : 'translateY(160px)',
                        transition: 'transform 200ms ease',
                    }}
                >
                    <IconPlus size={28} />
                </ActionIcon>
            </Affix>
        </AppShell>
    );
}
