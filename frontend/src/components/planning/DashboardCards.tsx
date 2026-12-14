import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { Anchor, Badge, Box, Button, Card, Divider, Group, Modal, Paper, Stack, Text, Title } from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { notifications } from '@mantine/notifications';
import { IconBolt, IconCheck, IconCircleCheck, IconPencil, IconPlayerSkipForward } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { allocationApi } from '../../api/allocation';
import { budgetsApi } from '../../api/budgets';
import { recurringApi } from '../../api/recurring';
import { transactionsApi } from '../../api/transactions';
import { useData } from '../../context/data';
import { useApiError } from '../../hooks/useApiError';
import { useLoad } from '../../hooks/useLoad';
import type { AutoPostedOccurrence, DueOccurrence, DueResponse } from '../../types/planning';
import { indexCategories, withEmoji } from '../../utils/categories';
import { gainColor, useFormat } from '../../utils/format';
import {
    DRIFT_ALERT_POINTS,
    allocationLabel,
    closestToLimit,
    driftAlerts,
    mergeAutoPosted,
    showsProjection,
    signedRecurringAmount,
} from '../../utils/planning';
import { PATHS } from '../layout/nav';
import { SectionCard } from '../SectionCard';
import { ErrorAlert, LoadingState } from '../states';
import { DriftText } from './AllocationBars';
import { BudgetMeter } from './BudgetMeter';
import { ConfirmOccurrenceForm } from './ConfirmOccurrenceForm';

/** Due occurrences shown before "show all" (catching up after months away can list many). */
const VISIBLE_DUE = 5;

const occurrenceKey = (o: { templateId: number; dueOn: string }) => `${o.templateId}|${o.dueOn}`;

/**
 * "In scadenza": the recurring occurrences waiting for the user, oldest first, with one-tap confirm, skip, and edit
 * before confirming; plus what this visit recorded automatically, each with an undo. Loading it is what auto-posts
 * (`GET /recurring/due`), so it loads once when the dashboard opens and again after each action. Hidden when there is
 * nothing to show.
 */
export function DueCard() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { accounts, categories, changed } = useData();
    const onApiError = useApiError();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const [response, setResponse] = useState<DueResponse | null>(null);
    const [autoPosted, setAutoPosted] = useState<AutoPostedOccurrence[]>([]);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState<string | null>(null);
    const [editing, setEditing] = useState<DueOccurrence | null>(null);
    const [showAll, setShowAll] = useState(false);
    const [attempt, setAttempt] = useState(0);
    const latest = useRef(0);

    useEffect(() => {
        const seq = ++latest.current;
        recurringApi.due().then(
            result => {
                // Each call returns only what it posted: keep those even from a superseded call.
                if (result.autoPosted.length > 0) {
                    setAutoPosted(previous => mergeAutoPosted(previous, result.autoPosted));
                    changed();
                }
                if (seq === latest.current) {
                    setResponse(result);
                    setError(null);
                }
            },
            err => {
                const message = onApiError(err);
                if (message && seq === latest.current) setError(message);
            },
        );
    }, [attempt, onApiError, changed]);

    const reload = useCallback(() => setAttempt(a => a + 1), []);
    const accountName = useMemo(() => {
        const byId = new Map((accounts ?? []).map(a => [a.id, a.name]));
        return (id: number | null) => (id == null ? null : (byId.get(id) ?? `#${id}`));
    }, [accounts]);
    const categoryIndex = useMemo(() => indexCategories(categories), [categories]);

    const handled = (item: DueOccurrence, message: string) => {
        setResponse(previous =>
            previous ? { ...previous, due: previous.due.filter(o => occurrenceKey(o) !== occurrenceKey(item)) } : previous,
        );
        notifications.show({ message, color: 'teal', icon: <IconCheck size={18} /> });
        changed();
        reload();
    };

    const act = async (item: DueOccurrence, action: 'confirm' | 'skip') => {
        const key = occurrenceKey(item);
        setBusy(key);
        try {
            if (action === 'confirm') {
                await recurringApi.confirm(item.templateId, item.dueOn);
                handled(item, t('planning.due.confirmed', { name: item.name }));
            } else {
                await recurringApi.skip(item.templateId, item.dueOn);
                handled(item, t('planning.due.skipped', { name: item.name }));
            }
        } catch (err) {
            const message = onApiError(err);
            if (message) notifications.show({ message, color: 'red' });
            reload();
        } finally {
            setBusy(null);
        }
    };

    const undo = async (posted: AutoPostedOccurrence) => {
        const key = occurrenceKey(posted);
        setBusy(key);
        try {
            await transactionsApi.delete(posted.transactionId);
            setAutoPosted(previous => previous.filter(o => occurrenceKey(o) !== key));
            changed();
            notifications.show({ message: t('planning.due.undone'), color: 'gray', autoClose: 8000 });
        } catch (err) {
            const message = onApiError(err);
            if (message) notifications.show({ message, color: 'red' });
        } finally {
            setBusy(null);
        }
    };

    // A failed load keeps the card (and the undo list of what was already posted), with the error inside it.
    const due = response?.due ?? [];
    if (!error && due.length === 0 && autoPosted.length === 0) return null;
    const today = response?.date ?? '';
    const visible = showAll ? due : due.slice(0, VISIBLE_DUE);

    return (
        <Card withBorder component="section" aria-labelledby="due-title" mb="md">
            <Group justify="space-between" mb="sm" gap="xs">
                <Group gap="xs">
                    <Title order={2} size="h4" id="due-title">
                        {t('planning.due.title')}
                    </Title>
                    {due.length > 0 && (
                        <Badge variant="filled" size="sm" circle={due.length < 10}>
                            {due.length}
                        </Badge>
                    )}
                </Group>
                <Anchor component={Link} to={PATHS.recurring} size="sm">
                    {t('planning.due.manage')}
                </Anchor>
            </Group>

            {error && (
                <Box mb={due.length > 0 || autoPosted.length > 0 ? 'md' : 0}>
                    <ErrorAlert message={error} onRetry={reload} />
                </Box>
            )}

            {autoPosted.length > 0 && (
                <Paper withBorder p="sm" radius="md" mb={due.length > 0 ? 'md' : 0} bg="var(--mantine-primary-color-light)">
                    <Group justify="space-between" mb={6} gap="xs">
                        <Group gap={6}>
                            <IconBolt size={16} aria-hidden />
                            <Text size="sm" fw={600}>
                                {t('planning.due.autoPostedTitle')}
                            </Text>
                        </Group>
                        <Button size="compact-xs" variant="subtle" onClick={() => setAutoPosted([])}>
                            {t('planning.due.dismiss')}
                        </Button>
                    </Group>
                    <Stack gap={6}>
                        {autoPosted.map(posted => {
                            const signed = signedRecurringAmount(posted.kind, posted.amount);
                            return (
                                <Group key={occurrenceKey(posted)} justify="space-between" gap="xs" wrap="nowrap">
                                    <Box miw={0}>
                                        <Text size="sm" truncate>
                                            {posted.name}
                                        </Text>
                                        <Text size="xs" c="dimmed">
                                            {fmt.date(posted.dueOn)}
                                        </Text>
                                    </Box>
                                    <Group gap="xs" wrap="nowrap">
                                        <Text size="sm" fw={600} c={gainColor(signed)} style={{ whiteSpace: 'nowrap' }}>
                                            {signed == null ? fmt.money(posted.amount, posted.currency) : fmt.signedMoney(signed, posted.currency)}
                                        </Text>
                                        <Button
                                            size="compact-sm"
                                            variant="default"
                                            loading={busy === occurrenceKey(posted)}
                                            onClick={() => void undo(posted)}
                                            aria-label={t('planning.due.undoAria', { name: posted.name, date: fmt.date(posted.dueOn) })}
                                        >
                                            {t('common.undo')}
                                        </Button>
                                    </Group>
                                </Group>
                            );
                        })}
                    </Stack>
                </Paper>
            )}

            {due.length > 0 && (
                <Stack gap={0}>
                    {visible.map((item, index) => {
                        const key = occurrenceKey(item);
                        const signed = signedRecurringAmount(item.kind, item.amount);
                        const category = item.categoryId == null ? undefined : categoryIndex.get(item.categoryId)?.category;
                        const accountsText = [accountName(item.accountId), accountName(item.toAccountId)].filter(Boolean).join(' → ');
                        const details = [category ? withEmoji(category) : null, accountsText].filter(Boolean).join(' · ');
                        const labels = { name: item.name, date: fmt.date(item.dueOn) };
                        return (
                            <Box key={key}>
                                {index > 0 && <Divider my="xs" />}
                                <Group justify="space-between" align="flex-start" gap="xs" wrap="nowrap">
                                    <Box miw={0}>
                                        <Text fw={600} truncate>
                                            {item.name}
                                        </Text>
                                        <Group gap={6} wrap="wrap">
                                            <Text size="sm" c="dimmed">
                                                {fmt.date(item.dueOn)}
                                            </Text>
                                            {item.dueOn === today ? (
                                                <Badge size="xs" variant="light" color="blue">
                                                    {t('planning.due.today')}
                                                </Badge>
                                            ) : (
                                                <Badge size="xs" variant="light" color="orange">
                                                    {t('planning.due.overdue')}
                                                </Badge>
                                            )}
                                        </Group>
                                        {details && (
                                            <Text size="sm" c="dimmed" truncate>
                                                {details}
                                            </Text>
                                        )}
                                    </Box>
                                    <Text fw={700} c={gainColor(signed)} style={{ whiteSpace: 'nowrap' }}>
                                        {signed == null ? fmt.money(item.amount, item.currency) : fmt.signedMoney(signed, item.currency)}
                                    </Text>
                                </Group>
                                {item.problem && (
                                    <Text size="xs" c="orange" mt={4}>
                                        {t('planning.due.problem', { problem: item.problem })}
                                    </Text>
                                )}
                                <Group gap="xs" mt={8} justify="flex-end">
                                    <Button
                                        size="compact-sm"
                                        variant="subtle"
                                        color="gray"
                                        leftSection={<IconPlayerSkipForward size={14} />}
                                        disabled={busy !== null}
                                        onClick={() => void act(item, 'skip')}
                                        aria-label={t('planning.due.skipAria', labels)}
                                    >
                                        {t('planning.due.skip')}
                                    </Button>
                                    <Button
                                        size="compact-sm"
                                        variant="light"
                                        leftSection={<IconPencil size={14} />}
                                        disabled={busy !== null}
                                        onClick={() => setEditing(item)}
                                        aria-label={t('planning.due.editAria', labels)}
                                    >
                                        {t('planning.due.edit')}
                                    </Button>
                                    <Button
                                        size="compact-sm"
                                        leftSection={<IconCheck size={14} />}
                                        loading={busy === key}
                                        disabled={busy !== null && busy !== key}
                                        onClick={() => void act(item, 'confirm')}
                                        aria-label={t('planning.due.confirmAria', labels)}
                                    >
                                        {t('planning.due.confirm')}
                                    </Button>
                                </Group>
                            </Box>
                        );
                    })}
                    {due.length > VISIBLE_DUE && (
                        <Button variant="subtle" size="compact-sm" mt="sm" style={{ alignSelf: 'center' }} onClick={() => setShowAll(s => !s)}>
                            {showAll ? t('planning.due.showLess') : t('planning.due.showAll', { count: due.length })}
                        </Button>
                    )}
                </Stack>
            )}

            <Modal
                opened={editing !== null}
                onClose={() => setEditing(null)}
                title={editing ? t('planning.due.editTitle', { name: editing.name }) : undefined}
                fullScreen={isMobile}
                radius={isMobile ? 0 : 'md'}
            >
                {editing && (
                    <ConfirmOccurrenceForm
                        key={occurrenceKey(editing)}
                        item={editing}
                        onCancel={() => setEditing(null)}
                        onConfirmed={() => {
                            const item = editing;
                            setEditing(null);
                            handled(item, t('planning.due.confirmed', { name: item.name }));
                        }}
                        onStale={message => {
                            setEditing(null);
                            notifications.show({ message, color: 'red' });
                            reload();
                        }}
                    />
                )}
            </Modal>
        </Card>
    );
}

/** The budgets closest to their limit this month; "no budgets" with a link when there are none. */
export function BudgetsCard() {
    const { t } = useTranslation();
    const { version } = useData();
    const loader = useCallback(() => {
        void version; // reload when transactions change
        return budgetsApi.progress();
    }, [version]);
    const budgets = useLoad(loader);
    const progress = budgets.data;
    const closest = progress ? closestToLimit(progress.budgets) : [];

    return (
        <SectionCard
            title={t('planning.budget.title')}
            link={{ to: PATHS.budgets, label: t('planning.budget.all') }}
            subtitle={
                <Text size="sm" c="dimmed">
                    {t('planning.budget.subtitle')}
                </Text>
            }
        >
            {budgets.error && <ErrorAlert message={budgets.error} onRetry={budgets.reload} />}
            {!progress ? (
                !budgets.error && <LoadingState />
            ) : closest.length === 0 ? (
                <Text size="sm" c="dimmed">
                    {t('planning.budget.empty')}{' '}
                    <Anchor component={Link} to={PATHS.budgets} size="sm">
                        {t('planning.budget.create')}
                    </Anchor>
                </Text>
            ) : (
                <Stack gap="md">
                    {closest.map(item => (
                        <BudgetMeter
                            key={item.budgetId}
                            item={item}
                            currency={progress.currency}
                            showProjected={showsProjection(progress.elapsedDays, progress.daysInMonth)}
                            compact
                        />
                    ))}
                </Stack>
            )}
        </SectionCard>
    );
}

/**
 * The allocation lines drifting beyond ±5 points from their target. When none does it says so (good news); without
 * targets it links to them; with positions missing a price it says why it shows nothing, since the weights would be
 * wrong.
 */
export function DriftCard() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { version } = useData();
    const loader = useCallback(() => {
        void version;
        return allocationApi.get();
    }, [version]);
    const allocation = useLoad(loader);
    const data = allocation.data;
    const hasTargets = data ? data.items.some(i => i.targetPct != null) : false;
    const drifting = data && data.missingPrices === 0 ? driftAlerts(data.items) : [];

    let body: ReactNode;
    if (!data) body = !allocation.error && <LoadingState />;
    else if (!hasTargets)
        body = (
            <Text size="sm" c="dimmed">
                {t('planning.allocation.noTargets')}{' '}
                <Anchor component={Link} to={PATHS.allocation} size="sm">
                    {t('planning.allocation.setTargets')}
                </Anchor>
            </Text>
        );
    else if (data.missingPrices > 0)
        body = (
            <Text size="sm" c="dimmed">
                {t('planning.allocation.missingPrices', { count: data.missingPrices })}
            </Text>
        );
    else if (drifting.length === 0)
        body = (
            <Group gap={6} wrap="nowrap" c="teal">
                <IconCircleCheck size={18} aria-hidden style={{ flexShrink: 0 }} />
                <Text size="sm">{t('planning.allocation.allWithin', { points: DRIFT_ALERT_POINTS })}</Text>
            </Group>
        );
    else
        body = (
            <Stack gap="sm">
                {drifting.map(item => (
                    <Group key={item.key} justify="space-between" gap="xs" wrap="wrap">
                        <Box miw={0}>
                            <Text size="sm" fw={600} truncate>
                                {allocationLabel(item, t)}
                            </Text>
                            <Text size="xs" c="dimmed">
                                {t('planning.allocation.line', { current: fmt.pct(item.currentPct), target: fmt.pct(item.targetPct) })}
                            </Text>
                        </Box>
                        <DriftText item={item} />
                    </Group>
                ))}
            </Stack>
        );

    return (
        <SectionCard
            title={t('dashboard.widgets.allocationDrift.title')}
            link={{ to: PATHS.allocation, label: t('planning.allocation.details') }}
            subtitle={
                <Text size="sm" c="dimmed">
                    {t('planning.allocation.subtitle', { points: DRIFT_ALERT_POINTS })}
                </Text>
            }
        >
            {allocation.error && <ErrorAlert message={allocation.error} onRetry={allocation.reload} />}
            {body}
        </SectionCard>
    );
}
