import { useCallback, useState } from 'react';
import { Alert, Button, Card, CopyButton, Group, List, Modal, Stack, Text, TextInput, Title } from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import { IconCheck, IconCopy, IconDeviceMobile } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { uploadKeyApi } from '../api/sharedStatements';
import { useApiError } from '../hooks/useApiError';
import { useLoad } from '../hooks/useLoad';
import { useFormat } from '../utils/format';
import { ErrorAlert } from './states';

/**
 * Sending statements from an iPhone, whose share menu can't list web apps: a shortcut posts the file with the user's
 * upload key (docs/phase-5-bank-import.md). Creates the key and shows how to build the shortcut with it.
 */
export function PhoneUploadCard() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const onApiError = useApiError();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const load = useCallback(() => uploadKeyApi.status(), []);
    const status = useLoad(load);
    /** The key just created; it is only known while the guide is open. */
    const [key, setKey] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const run = async (action: () => Promise<void>) => {
        setBusy(true);
        try {
            await action();
            status.reload();
        } catch (err) {
            const message = onApiError(err);
            if (message) notifications.show({ message, color: 'red' });
        } finally {
            setBusy(false);
        }
    };
    const create = () => run(async () => setKey((await uploadKeyApi.create()).key));

    const confirmReplace = () =>
        modals.openConfirmModal({
            title: t('settings.phone.replaceTitle'),
            children: <Text size="sm">{t('settings.phone.replaceConfirm')}</Text>,
            labels: { confirm: t('settings.phone.replace'), cancel: t('common.cancel') },
            onConfirm: () => void create(),
        });
    const confirmTurnOff = () =>
        modals.openConfirmModal({
            title: t('settings.phone.turnOffTitle'),
            children: <Text size="sm">{t('settings.phone.turnOffConfirm')}</Text>,
            labels: { confirm: t('settings.phone.turnOff'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: () =>
                void run(async () => {
                    await uploadKeyApi.revoke();
                    notifications.show({ message: t('settings.phone.turnedOff'), color: 'gray' });
                }),
        });

    return (
        <Card withBorder>
            <Stack gap="xs">
                <Title order={2} size="h4">
                    {t('settings.phone.title')}
                </Title>
                <Text size="sm">{t('settings.phone.intro')}</Text>
                <Text size="sm" c="dimmed">
                    {t('settings.phone.android')}
                </Text>
                {status.error && <ErrorAlert message={status.error} onRetry={status.reload} />}
                {status.data?.active && (
                    <>
                        <Text size="sm">
                            {t('settings.phone.active', { when: fmt.dateTime(status.data.createdAt) })}{' '}
                            {status.data.lastUsedAt
                                ? t('settings.phone.lastUsed', { when: fmt.dateTime(status.data.lastUsedAt) })
                                : t('settings.phone.neverUsed')}
                        </Text>
                        <Group gap="xs">
                            <Button variant="default" loading={busy} onClick={confirmReplace}>
                                {t('settings.phone.replace')}
                            </Button>
                            <Button variant="subtle" color="red" disabled={busy} onClick={confirmTurnOff}>
                                {t('settings.phone.turnOff')}
                            </Button>
                        </Group>
                    </>
                )}
                {status.data && !status.data.active && (
                    <Button
                        variant="light"
                        leftSection={<IconDeviceMobile size={18} />}
                        loading={busy}
                        onClick={() => void create()}
                        style={{ alignSelf: 'flex-start' }}
                    >
                        {t('settings.phone.setUp')}
                    </Button>
                )}
            </Stack>

            <Modal
                opened={key !== null}
                onClose={() => setKey(null)}
                title={t('settings.phone.guideTitle')}
                // A tap outside would lose the key.
                closeOnClickOutside={false}
                fullScreen={isMobile}
                radius={isMobile ? 0 : 'md'}
                size="lg"
            >
                {key && (
                    <Stack gap="md">
                        <Alert color="orange" variant="light">
                            {t('settings.phone.keyOnce')}
                        </Alert>
                        <CopyField label={t('settings.phone.header')} value="Authorization" />
                        <CopyField label={t('settings.phone.key')} value={`Bearer ${key}`} />
                        <CopyField label={t('settings.phone.address')} value={`${window.location.origin}/api/shared-statements`} />
                        <List type="ordered" size="sm" spacing="xs">
                            <List.Item>{t('settings.phone.step1')}</List.Item>
                            <List.Item>{t('settings.phone.step2')}</List.Item>
                            <List.Item>{t('settings.phone.step3')}</List.Item>
                            <List.Item>{t('settings.phone.step4')}</List.Item>
                            <List.Item>{t('settings.phone.step5')}</List.Item>
                            <List.Item>{t('settings.phone.step6')}</List.Item>
                        </List>
                        <Text size="sm">{t('settings.phone.use')}</Text>
                        <Button onClick={() => setKey(null)} style={{ alignSelf: 'flex-end' }}>
                            {t('settings.phone.done')}
                        </Button>
                    </Stack>
                )}
            </Modal>
        </Card>
    );
}

function CopyField({ label, value }: { label: string; value: string }) {
    const { t } = useTranslation();
    return (
        <Group gap="xs" align="flex-end" wrap="nowrap">
            <TextInput label={label} value={value} readOnly onFocus={event => event.currentTarget.select()} style={{ flex: 1 }} />
            <CopyButton value={value}>
                {({ copied, copy }) => (
                    <Button
                        variant="default"
                        onClick={copy}
                        leftSection={copied ? <IconCheck size={16} /> : <IconCopy size={16} />}
                        aria-label={t('settings.phone.copyAria', { what: label })}
                    >
                        {copied ? t('settings.phone.copied') : t('settings.phone.copy')}
                    </Button>
                )}
            </CopyButton>
        </Group>
    );
}
