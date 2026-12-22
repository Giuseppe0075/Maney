import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { useRegisterSW } from 'virtual:pwa-register/react';
import { toast } from '../ui/toast';

/** How often an open app asks the server for a new version. */
const UPDATE_CHECK_MS = 60 * 60 * 1000;

/**
 * Registers the service worker. When a new version has been downloaded it says so; reloading is left to the user, so a
 * half-typed movement is never lost.
 */
export function PwaUpdater() {
    const { t } = useTranslation();
    const {
        needRefresh: [needRefresh],
        updateServiceWorker,
    } = useRegisterSW({
        onRegisteredSW(_url, registration) {
            if (!registration) return;
            window.setInterval(() => {
                if (navigator.onLine) void registration.update();
            }, UPDATE_CHECK_MS);
        },
    });

    useEffect(() => {
        if (!needRefresh) return;
        toast({
            kind: 'note',
            title: t('app.updateAvailable'),
            message: t('app.updateDetail'),
            timeout: 0,
            action: { label: t('app.updateAction'), onClick: () => void updateServiceWorker(true) },
        });
    }, [needRefresh, updateServiceWorker, t]);

    return null;
}
