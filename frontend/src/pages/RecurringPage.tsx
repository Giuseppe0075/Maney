import { useCallback, useEffect, useMemo, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { ActionIcon, Badge, Box, Button, Card, Group, Menu, Modal, Stack, Switch, Text } from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import { IconBolt, IconDotsVertical, IconPencil, IconPlus, IconRepeat, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { recurringApi } from '../api/recurring';
import { RecurringForm } from '../components/planning/RecurringForm';
import { SectionTabs } from '../components/layout/SectionTabs';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useFormError } from '../hooks/useApiError';
import { useLoad } from '../hooks/useLoad';
import type { MakeRecurringState, RecurringTemplate, RecurringTemplateRequest } from '../types/planning';
import { indexCategories, withEmoji } from '../utils/categories';
import { gainColor, today, useFormat } from '../utils/format';
import { describeSchedule, requestOf, signedRecurringAmount, templateFromTransaction } from '../utils/planning';

type Editing =
    | { mode: 'new' }
    | { mode: 'edit'; template: RecurringTemplate }
    | { mode: 'draft'; draft: RecurringTemplateRequest; from: string };

const capitalize = (text: string) => (text ? text.charAt(0).toUpperCase() + text.slice(1) : text);

/** The recurring templates with their schedule and next date; create, edit, pause/reactivate, delete. */
export function RecurringPage() {
    const { t } = useTranslation();
    const location = useLocation();
    const navigate = useNavigate();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const toFormError = useFormError();
    const templates = useLoad(recurringApi.list);
    const { reload } = templates;

    // "Rendi ricorrente" arrives with the transaction in the router state: open the form pre-filled once.
    const [editing, setEditing] = useState<Editing | null>(() => {
        const state = location.state as MakeRecurringState | null;
        if (!state?.fromTransaction) return null;
        const draft = templateFromTransaction(state.fromTransaction, state.name, today());
        return draft ? { mode: 'draft', draft, from: state.fromTransaction.date } : null;
    });
    useEffect(() => {
        if (location.state != null) navigate(location.pathname, { replace: true, state: null });
    }, [location.state, location.pathname, navigate]);

    const [toggling, setToggling] = useState<number | null>(null);

    const toggleActive = useCallback(
        async (template: RecurringTemplate) => {
            setToggling(template.id);
            try {
                const saved = await recurringApi.update(template.id, { ...requestOf(template), active: !template.active });
                notifications.show({
                    message: saved.active ? t('recurring.resumedDone', { name: saved.name }) : t('recurring.pausedDone', { name: saved.name }),
                    color: saved.active ? 'teal' : 'gray',
                    autoClose: 6000,
                });
                reload();
            } catch (err) {
                const result = toFormError(err);
                if (result) notifications.show({ message: result.message, color: 'red' });
            } finally {
                setToggling(null);
            }
        },
        [reload, t, toFormError],
    );

    const confirmDelete = (template: RecurringTemplate) =>
        modals.openConfirmModal({
            title: t('recurring.deleteTitle'),
            children: <Text size="sm">{t('recurring.deleteConfirm', { name: template.name })}</Text>,
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await recurringApi.delete(template.id);
                    notifications.show({ message: t('recurring.deleted'), color: 'gray' });
                    reload();
                } catch (err) {
                    const result = toFormError(err);
                    if (result) notifications.show({ message: result.message, color: 'red' });
                }
            },
        });

    const list = templates.data;
    const title = editing?.mode === 'edit' ? t('recurring.edit') : t('recurring.add');

    return (
        <>
            <PageHeader title={t('transactions.title')}>
                <Button leftSection={<IconPlus size={18} />} onClick={() => setEditing({ mode: 'new' })}>
                    {t('recurring.add')}
                </Button>
            </PageHeader>
            <SectionTabs section="transactions" />

            {templates.error && <ErrorAlert message={templates.error} onRetry={reload} />}
            {!list && !templates.error && <LoadingState />}
            {list && list.length === 0 && (
                <Empty title={t('recurring.empty')} description={t('recurring.emptyHint')} icon={<IconRepeat size={32} stroke={1.5} />}>
                    <Button leftSection={<IconPlus size={16} />} onClick={() => setEditing({ mode: 'new' })}>
                        {t('recurring.add')}
                    </Button>
                </Empty>
            )}
            {list && list.length > 0 && (
                <Stack gap="sm">
                    {list.map(template => (
                        <TemplateCard
                            key={template.id}
                            template={template}
                            toggling={toggling === template.id}
                            onToggle={() => void toggleActive(template)}
                            onEdit={() => setEditing({ mode: 'edit', template })}
                            onDelete={() => confirmDelete(template)}
                        />
                    ))}
                </Stack>
            )}

            <Modal
                opened={editing !== null}
                onClose={() => setEditing(null)}
                title={title}
                size="lg"
                fullScreen={isMobile}
                radius={isMobile ? 0 : 'md'}
            >
                {editing && (
                    <RecurringForm
                        key={editing.mode === 'edit' ? editing.template.id : editing.mode}
                        template={editing.mode === 'edit' ? editing.template : undefined}
                        draft={editing.mode === 'draft' ? editing.draft : undefined}
                        draftFrom={editing.mode === 'draft' ? editing.from : undefined}
                        onCancel={() => setEditing(null)}
                        onSaved={() => {
                            setEditing(null);
                            reload();
                        }}
                    />
                )}
            </Modal>
        </>
    );
}

function TemplateCard({
    template,
    toggling,
    onToggle,
    onEdit,
    onDelete,
}: {
    template: RecurringTemplate;
    toggling: boolean;
    onToggle: () => void;
    onEdit: () => void;
    onDelete: () => void;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { accounts, categories } = useData();
    const accountName = useMemo(() => {
        const byId = new Map((accounts ?? []).map(a => [a.id, a.name]));
        return (id: number | null) => (id == null ? null : (byId.get(id) ?? `#${id}`));
    }, [accounts]);
    const category = template.categoryId == null ? undefined : indexCategories(categories).get(template.categoryId)?.category;
    const signed = signedRecurringAmount(template.kind, template.amount);
    const accountsText = [accountName(template.accountId), accountName(template.toAccountId)].filter(Boolean).join(' → ');
    const details = [category ? withEmoji(category) : null, accountsText].filter(Boolean).join(' · ');
    const finished = template.nextDueOn == null;

    return (
        <Card withBorder padding="md" opacity={template.active && !finished ? 1 : 0.75}>
            <Group justify="space-between" align="flex-start" wrap="nowrap" gap="sm">
                <Box miw={0}>
                    <Group gap={6} wrap="wrap">
                        <Text fw={600}>{template.name}</Text>
                        <Badge size="xs" variant="light" color={template.kind === 'EXPENSE' ? 'red' : template.kind === 'INCOME' ? 'teal' : 'blue'}>
                            {t(`kinds.${template.kind}`)}
                        </Badge>
                        {template.autoPost && (
                            <Badge size="xs" variant="light" color="grape" leftSection={<IconBolt size={10} />}>
                                {t('recurring.autoPost')}
                            </Badge>
                        )}
                        {!template.active && (
                            <Badge size="xs" variant="outline" color="gray">
                                {t('recurring.paused')}
                            </Badge>
                        )}
                    </Group>
                    <Text size="sm">{capitalize(describeSchedule(template, t, fmt))}</Text>
                    {details && (
                        <Text size="sm" c="dimmed" truncate>
                            {details}
                        </Text>
                    )}
                </Box>
                <Group gap={4} wrap="nowrap" align="flex-start">
                    <Text fw={700} c={gainColor(signed)} style={{ whiteSpace: 'nowrap' }}>
                        {signed == null ? fmt.money(template.amount, template.currency) : fmt.signedMoney(signed, template.currency)}
                    </Text>
                    <Menu position="bottom-end" withinPortal>
                        <Menu.Target>
                            <ActionIcon variant="subtle" color="gray" aria-label={t('recurring.actionsFor', { name: template.name })}>
                                <IconDotsVertical size={18} />
                            </ActionIcon>
                        </Menu.Target>
                        <Menu.Dropdown>
                            <Menu.Item leftSection={<IconPencil size={16} />} onClick={onEdit}>
                                {t('common.edit')}
                            </Menu.Item>
                            <Menu.Divider />
                            <Menu.Item color="red" leftSection={<IconTrash size={16} />} onClick={onDelete}>
                                {t('common.delete')}
                            </Menu.Item>
                        </Menu.Dropdown>
                    </Menu>
                </Group>
            </Group>
            <Group justify="space-between" mt="sm" gap="xs" wrap="wrap">
                <Text size="sm" c={finished ? 'dimmed' : undefined} fw={finished ? 400 : 500}>
                    {finished ? t('recurring.finished') : t('recurring.next', { date: fmt.date(template.nextDueOn) })}
                    {template.endOn && !finished && (
                        <Text span size="sm" c="dimmed">
                            {' · '}
                            {t('recurring.until', { date: fmt.date(template.endOn) })}
                        </Text>
                    )}
                </Text>
                <Switch
                    label={t('recurring.activeToggle')}
                    aria-label={t('recurring.activeToggleAria', { name: template.name })}
                    checked={template.active}
                    disabled={toggling}
                    onChange={onToggle}
                    labelPosition="left"
                    size="sm"
                />
            </Group>
        </Card>
    );
}
