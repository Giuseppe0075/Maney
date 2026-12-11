import { useEffect } from 'react';
import { Button, Group, Text } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconRefresh } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { useRegisterSW } from 'virtual:pwa-register/react';

const UPDATE_NOTIFICATION = 'pwa-update';
/** How often an open app asks the server for a new version. */
const UPDATE_CHECK_MS = 60 * 60 * 1000;

/**
 * Registers the service worker. When a new version has been downloaded it shows a notification; reloading is left to
 * the user so that a half-typed transaction is never lost.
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
        notifications.show({
            id: UPDATE_NOTIFICATION,
            autoClose: false,
            withCloseButton: true,
            icon: <IconRefresh size={18} />,
            title: t('app.updateAvailable'),
            message: (
                <Group justify="space-between" gap="xs" mt={4}>
                    <Text size="sm">{t('app.updateDetail')}</Text>
                    <Button size="xs" onClick={() => void updateServiceWorker(true)}>
                        {t('app.updateAction')}
                    </Button>
                </Group>
            ),
        });
    }, [needRefresh, updateServiceWorker, t]);

    return null;
}
