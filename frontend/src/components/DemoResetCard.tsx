import { useState } from 'react';
import { Alert, Button, Card, Group, Modal, Stack, Text, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconRefresh } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import { demoApi } from '../api/demo';
import { useData } from '../context/data';
import { useApiError } from '../hooks/useApiError';
import { PATHS } from './layout/nav';

/** Only in a demo account: puts back the made-up data, so the app can be shown again from a clean start. */
export function DemoResetCard() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const { changed } = useData();
    const onApiError = useApiError();
    const [open, setOpen] = useState(false);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);

    const close = () => {
        if (busy) return;
        setOpen(false);
        setError(null);
    };

    const reset = async () => {
        setBusy(true);
        setError(null);
        try {
            await demoApi.reset();
            changed();
            setOpen(false);
            notifications.show({ color: 'teal', message: t('settings.demo.done') });
            navigate(PATHS.dashboard);
        } catch (err) {
            const message = onApiError(err);
            if (message) setError(message);
        } finally {
            setBusy(false);
        }
    };

    return (
        <Card withBorder>
            <Stack gap="xs">
                <Title order={2} size="h4">
                    {t('settings.demo.title')}
                </Title>
                <Text size="sm">{t('settings.demo.intro')}</Text>
                <Button leftSection={<IconRefresh size={18} />} onClick={() => setOpen(true)} style={{ alignSelf: 'flex-start' }}>
                    {t('settings.demo.open')}
                </Button>
            </Stack>

            <Modal opened={open} onClose={close} title={t('settings.demo.confirmTitle')} centered>
                <Stack gap="sm">
                    <Text size="sm">{t('settings.demo.confirm')}</Text>
                    {error && <Alert color="red">{error}</Alert>}
                    <Group justify="flex-end">
                        <Button variant="default" onClick={close} disabled={busy}>
                            {t('common.cancel')}
                        </Button>
                        <Button onClick={() => void reset()} loading={busy}>
                            {t('settings.demo.submit')}
                        </Button>
                    </Group>
                </Stack>
            </Modal>
        </Card>
    );
}
