import { useCallback } from 'react';
import { Link } from 'react-router-dom';
import { Button, Group, Stack, Text, type MantineSpacing } from '@mantine/core';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import { useTranslation } from 'react-i18next';
import { sharedStatementsApi } from '../../api/sharedStatements';
import { useApiError } from '../../hooks/useApiError';
import { usePolledLoad } from '../../hooks/usePolledLoad';
import type { SharedStatement } from '../../types/bankImport';
import { useFormat } from '../../utils/format';
import { PATHS } from '../layout/nav';
import { SectionCard } from '../SectionCard';

/**
 * Statements sent from an iPhone, each to import or discard. Checked again whenever the app comes back to the front,
 * which is when a file has just been sent. Hidden when there are none, and when they can't be loaded: the pages around
 * it say so already.
 */
export function SharedInbox({ mb }: { mb?: MantineSpacing }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const onApiError = useApiError();
    const load = useCallback(() => sharedStatementsApi.list(), []);
    const inbox = usePolledLoad(load);

    const confirmDiscard = (statement: SharedStatement) =>
        modals.openConfirmModal({
            title: t('bankImport.shared.discardTitle'),
            children: <Text size="sm">{t('bankImport.shared.discardConfirm', { when: fmt.dateTime(statement.receivedAt) })}</Text>,
            labels: { confirm: t('bankImport.shared.discard'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await sharedStatementsApi.delete(statement.id);
                } catch (err) {
                    const message = onApiError(err);
                    if (message) notifications.show({ message, color: 'red' });
                } finally {
                    inbox.reload();
                }
            },
        });

    if (!inbox.data || inbox.data.length === 0) return null;
    return (
        <Stack mb={mb}>
            <SectionCard title={t('bankImport.shared.inboxTitle')}>
                <Stack gap="sm">
                    {inbox.data.map(statement => {
                        const when = fmt.dateTime(statement.receivedAt);
                        return (
                            <Group key={statement.id} justify="space-between" gap="xs">
                                <Text size="sm">{t('bankImport.shared.receivedAt', { when })}</Text>
                                <Group gap="xs">
                                    <Button
                                        size="compact-sm"
                                        variant="subtle"
                                        color="gray"
                                        aria-label={t('bankImport.shared.discardAria', { when })}
                                        onClick={() => confirmDiscard(statement)}
                                    >
                                        {t('bankImport.shared.discard')}
                                    </Button>
                                    <Button
                                        size="compact-sm"
                                        component={Link}
                                        to={`${PATHS.bankImport}?shared=${statement.id}`}
                                        aria-label={t('bankImport.shared.openAria', { when })}
                                    >
                                        {t('bankImport.shared.open')}
                                    </Button>
                                </Group>
                            </Group>
                        );
                    })}
                </Stack>
            </SectionCard>
        </Stack>
    );
}
