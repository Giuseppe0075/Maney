import type { ReactNode } from 'react';
import { Alert, Button, Center, EmptyState, Group, Loader, Stack, Text, Title } from '@mantine/core';
import { IconAlertTriangle, IconInbox } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';

export function LoadingState({ label }: { label?: string }) {
    const { t } = useTranslation();
    return (
        <Center py="xl" role="status" aria-live="polite">
            <Group gap="sm">
                <Loader size="sm" />
                <Text c="dimmed">{label ?? t('common.loading')}</Text>
            </Group>
        </Center>
    );
}

/** An error message, with a retry button when `onRetry` is given. */
export function ErrorAlert({ message, onRetry, title }: { message: string; onRetry?: () => void; title?: string }) {
    const { t } = useTranslation();
    return (
        <Alert color="red" variant="light" icon={<IconAlertTriangle size={18} />} title={title ?? t('errors.title')}>
            <Stack gap="xs" align="flex-start">
                <Text size="sm" style={{ whiteSpace: 'pre-line' }}>
                    {message}
                </Text>
                {onRetry && (
                    <Button size="xs" variant="light" color="red" onClick={onRetry}>
                        {t('common.retry')}
                    </Button>
                )}
            </Stack>
        </Alert>
    );
}

export function Empty({
    title,
    description,
    icon,
    children,
}: {
    title: string;
    description?: ReactNode;
    icon?: ReactNode;
    children?: ReactNode;
}) {
    return (
        <EmptyState
            py="xl"
            title={title}
            description={description}
            icon={icon ?? <IconInbox size={32} stroke={1.5} />}
            withIndicatorBackground
        >
            {children && <EmptyState.Actions>{children}</EmptyState.Actions>}
        </EmptyState>
    );
}

/** Page title with optional actions on the right; `description` is a short dimmed line under the title. */
export function PageHeader({ title, description, children }: { title: string; description?: string; children?: ReactNode }) {
    const heading = (
        <Title order={1} size="h2">
            {title}
        </Title>
    );
    return (
        <Group justify="space-between" align="center" mb="md" wrap="wrap" gap="sm">
            {description ? (
                <Stack gap={2}>
                    {heading}
                    <Text size="sm" c="dimmed">
                        {description}
                    </Text>
                </Stack>
            ) : (
                heading
            )}
            {children && <Group gap="xs">{children}</Group>}
        </Group>
    );
}
