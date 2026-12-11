import { useState } from 'react';
import { Alert, Button, Card, Group, List, Modal, Stack, Text, TextInput, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import { authApi } from '../api/auth';
import { useData } from '../context/data';
import { useApiError } from '../hooks/useApiError';
import { PATHS } from './layout/nav';
import { confirmsDeletion } from '../utils/confirm';

/**
 * "Delete all my data", for starting again (for example re-importing the sheet). The user must type a word before the
 * button works; the login stays.
 */
export function DeleteDataCard() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const { changed } = useData();
    const onApiError = useApiError();
    const [open, setOpen] = useState(false);
    const [typed, setTyped] = useState('');
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const word = t('settings.deleteData.word');

    const close = () => {
        if (busy) return;
        setOpen(false);
        setTyped('');
        setError(null);
    };

    const submit = async () => {
        setBusy(true);
        setError(null);
        try {
            await authApi.deleteData();
            changed();
            setOpen(false);
            setTyped('');
            notifications.show({ color: 'teal', message: t('settings.deleteData.done') });
            navigate(PATHS.dashboard);
        } catch (err) {
            const message = onApiError(err);
            if (message) setError(message);
        } finally {
            setBusy(false);
        }
    };

    return (
        <Card withBorder style={{ borderColor: 'var(--mantine-color-red-outline)' }}>
            <Stack gap="xs">
                <Title order={2} size="h4">
                    {t('settings.deleteData.title')}
                </Title>
                <Text size="sm">{t('settings.deleteData.intro')}</Text>
                <Button
                    color="red"
                    variant="outline"
                    leftSection={<IconTrash size={18} />}
                    onClick={() => setOpen(true)}
                    style={{ alignSelf: 'flex-start' }}
                >
                    {t('settings.deleteData.open')}
                </Button>
            </Stack>

            <Modal opened={open} onClose={close} title={t('settings.deleteData.confirmTitle')} centered>
                <form
                    onSubmit={event => {
                        event.preventDefault();
                        if (confirmsDeletion(typed, word)) void submit();
                    }}
                >
                    <Stack gap="sm">
                        <Text size="sm">{t('settings.deleteData.goes')}</Text>
                        <List size="sm" spacing={2}>
                            <List.Item>{t('settings.deleteData.goesLedger')}</List.Item>
                            <List.Item>{t('settings.deleteData.goesCategories')}</List.Item>
                            <List.Item>{t('settings.deleteData.goesRest')}</List.Item>
                        </List>
                        <Text size="sm">{t('settings.deleteData.stays')}</Text>
                        <Alert color="red" variant="light">
                            {t('settings.deleteData.irreversible')}
                        </Alert>
                        <TextInput
                            label={t('settings.deleteData.typeLabel', { word })}
                            value={typed}
                            onChange={event => setTyped(event.currentTarget.value)}
                            autoComplete="off"
                            data-autofocus
                            disabled={busy}
                        />
                        {error && <Alert color="red">{error}</Alert>}
                        <Group justify="flex-end">
                            <Button variant="default" onClick={close} disabled={busy}>
                                {t('common.cancel')}
                            </Button>
                            <Button type="submit" color="red" loading={busy} disabled={!confirmsDeletion(typed, word)}>
                                {t('settings.deleteData.submit')}
                            </Button>
                        </Group>
                    </Stack>
                </form>
            </Modal>
        </Card>
    );
}
