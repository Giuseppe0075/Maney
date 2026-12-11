import { Alert } from '@mantine/core';
import { useNetwork } from '@mantine/hooks';
import { IconWifiOff } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';

/** The app shell works offline, the data doesn't: say so instead of showing stale or failing screens silently. */
export function OfflineBanner() {
    const { online } = useNetwork();
    const { t } = useTranslation();
    if (online) return null;
    return (
        <Alert color="orange" variant="light" icon={<IconWifiOff size={18} />} title={t('app.offline')} mb="md" role="status">
            {t('app.offlineDetail')}
        </Alert>
    );
}
