import { useEffect, useState } from 'react';
import { Box, Button, Text } from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import { IconCheck, IconLayoutDashboard, IconPlus, IconRestore } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { dashboardApi } from '../api/dashboard';
import { AddWidgetDrawer } from '../components/dashboard/AddWidgetDrawer';
import { DashboardDataProvider } from '../components/dashboard/DashboardDataProvider';
import { DashboardGrid } from '../components/dashboard/DashboardGrid';
import { REGISTRY } from '../components/dashboard/registry';
import { SharedInbox } from '../components/bankimport/SharedInbox';
import { DueCard } from '../components/planning/DashboardCards';
import { ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useApiError } from '../hooks/useApiError';
import type { DashboardLayout, WidgetType } from '../types/dashboard';
import { addWidget, defaultLayout, sanitize } from '../utils/dashboardLayout';

const DEFAULT_LAYOUT = defaultLayout();
const ADDED_NOTICE = 'dashboard-widget-added';

const sameLayout = (a: DashboardLayout, b: DashboardLayout) => JSON.stringify(a) === JSON.stringify(b);

/**
 * The landing page: statements sent from a phone and the recurring items due, pinned on top, then the widgets the user arranged (or the default
 * ones). "Personalizza" enters edit mode on a draft: drag, resize, add, remove and configure widgets, then save
 * (`PUT`) or cancel. "Ripristina predefinita" deletes the saved layout at once.
 */
export function DashboardPage() {
    const { t } = useTranslation();
    const onApiError = useApiError();
    /** The saved layout, sanitized; null when the user follows the default. */
    const [saved, setSaved] = useState<DashboardLayout | null>(null);
    const [loaded, setLoaded] = useState(false);
    /** The layout being edited; null outside edit mode. */
    const [draft, setDraft] = useState<DashboardLayout | null>(null);
    const [busy, setBusy] = useState(false);
    const [catalogOpen, setCatalogOpen] = useState(false);
    // On a phone the edit buttons share a narrow header.
    const buttonSize = useMediaQuery('(max-width: 48em)') ? 'xs' : 'sm';

    /** Why the saved layout could not be loaded; until a load succeeds, editing is off so a save cannot overwrite it. */
    const [loadError, setLoadError] = useState<string | null>(null);
    const [loadAttempt, setLoadAttempt] = useState(0);

    useEffect(() => {
        let cancelled = false;
        dashboardApi.get().then(
            layout => {
                if (cancelled) return;
                setSaved(sanitize(layout, REGISTRY));
                setLoadError(null);
                setLoaded(true);
            },
            err => {
                // A 401 navigates to the login page (null message). Otherwise the default layout shows meanwhile.
                const message = onApiError(err);
                if (cancelled) return;
                if (message) setLoadError(message);
                setLoaded(true);
            },
        );
        return () => {
            cancelled = true;
        };
    }, [onApiError, loadAttempt]);

    const base = saved ?? DEFAULT_LAYOUT;
    const shown = draft ?? base;
    const editing = draft !== null;

    const add = (type: WidgetType) => {
        if (!draft) return;
        setDraft(addWidget(draft, type, crypto.randomUUID(), REGISTRY));
        // One notice at a time, however many widgets are added in a row.
        notifications.hide(ADDED_NOTICE);
        notifications.show({ id: ADDED_NOTICE, message: t('dashboard.catalog.added', { name: t(`dashboard.widgets.${type}.title`) }), color: 'teal' });
    };

    const save = async () => {
        if (!draft) return;
        setBusy(true);
        try {
            const result = await dashboardApi.save(draft);
            setSaved(sanitize(result, REGISTRY) ?? draft);
            setDraft(null);
            setCatalogOpen(false);
            notifications.show({ message: t('dashboard.edit.saved'), color: 'teal', icon: <IconCheck size={18} /> });
        } catch (err) {
            const message = onApiError(err);
            if (message) notifications.show({ message, color: 'red' });
        } finally {
            setBusy(false);
        }
    };

    const reset = () =>
        modals.openConfirmModal({
            title: t('dashboard.edit.resetTitle'),
            children: <Text size="sm">{t('dashboard.edit.resetConfirm')}</Text>,
            labels: { confirm: t('dashboard.edit.reset'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                setBusy(true);
                try {
                    await dashboardApi.reset();
                    setSaved(null);
                    setDraft(null);
                    setCatalogOpen(false);
                    notifications.show({ message: t('dashboard.edit.resetDone'), color: 'teal' });
                } catch (err) {
                    const message = onApiError(err);
                    if (message) notifications.show({ message, color: 'red' });
                } finally {
                    setBusy(false);
                }
            },
        });

    const cancel = () => {
        setDraft(null);
        setCatalogOpen(false);
    };

    return (
        <>
            <PageHeader title={t('nav.dashboard')}>
                {!loaded ? null : editing ? (
                    <>
                        <Button size={buttonSize} variant="light" leftSection={<IconPlus size={16} />} onClick={() => setCatalogOpen(true)}>
                            {t('dashboard.edit.add')}
                        </Button>
                        {saved && (
                            <Button size={buttonSize} variant="subtle" color="red" leftSection={<IconRestore size={16} />} onClick={reset} disabled={busy}>
                                {t('dashboard.edit.reset')}
                            </Button>
                        )}
                        <Button size={buttonSize} variant="default" onClick={cancel} disabled={busy}>
                            {t('common.cancel')}
                        </Button>
                        <Button size={buttonSize} onClick={() => void save()} loading={busy} disabled={sameLayout(draft, base)}>
                            {t('common.save')}
                        </Button>
                    </>
                ) : (
                    <Button
                        variant="default"
                        leftSection={<IconLayoutDashboard size={16} />}
                        onClick={() => setDraft(base)}
                        disabled={loadError !== null}
                    >
                        {t('dashboard.edit.customize')}
                    </Button>
                )}
            </PageHeader>
            <SharedInbox mb="md" />
            <DueCard />
            {loadError && (
                <Box mb="md">
                    <ErrorAlert
                        title={t('dashboard.edit.loadError')}
                        message={loadError}
                        onRetry={() => setLoadAttempt(a => a + 1)}
                    />
                </Box>
            )}
            <DashboardDataProvider
                withHistory={shown.widgets.some(w => w.type === 'netWorthHistory' || w.type === 'monthTable')}
                withExposure={shown.widgets.some(w => w.type === 'breakdown')}
            >
                {loaded ? <DashboardGrid layout={shown} editing={editing} onChange={setDraft} /> : <LoadingState />}
            </DashboardDataProvider>
            <AddWidgetDrawer opened={catalogOpen && editing} onClose={() => setCatalogOpen(false)} layout={shown} onAdd={add} />
        </>
    );
}
