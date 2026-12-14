import { useEffect, useMemo, useState } from 'react';
import { Alert, Badge, Box, Button, Card, Group, Modal, Progress, Select, Stack, Text } from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { notifications } from '@mantine/notifications';
import { IconAlertTriangle, IconArrowLeft, IconArrowRight, IconCheck, IconCopy, IconPlayerSkipForward } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import type { BankImportRow } from '../../types/bankImport';
import { canAccept } from '../../utils/bankReview';
import { categoryEmoji, categoryOptions, categoryPath } from '../../utils/categories';
import { gainColor, useFormat } from '../../utils/format';
import { MAX_ALTERNATIVE_KEYS, nextPendingIndex, pendingOrder } from '../../utils/jev';
import { NUMERIC_CELL } from '../charts/style';
import { ROW_STATUS_COLOR, refusalText } from './labels';
import { KindControl, NoteAndTags, RememberField, SuggestionBadge, TransferAccountSelect, UnsureBadge, type RowsContext } from './ReviewRows';

interface Props {
    opened: boolean;
    onClose: () => void;
    /** Every row of the import (with the local edits), in table order. */
    rows: BankImportRow[];
    context: RowsContext;
}

/**
 * The quick review (docs/jev-suggestions.md): one pending row at a time, with its suggested category, Jev's
 * alternatives, kind, note, tags and "remember". Accept and Skip save through the review session and move on.
 */
export function QuickReview({ opened, onClose, rows, context }: Props) {
    const { t } = useTranslation();
    const isMobile = useMediaQuery('(max-width: 48em)');
    return (
        <Modal opened={opened} onClose={onClose} title={t('bankImport.quick.title')} size="lg" fullScreen={isMobile}>
            {/* Mounted only while open: each opening walks the rows pending at that moment. */}
            <QuickReviewBody rows={rows} context={context} onClose={onClose} showKeys={!isMobile} />
        </Modal>
    );
}

/** Keys typed into a text field (or a select's search) are the field's, not shortcuts. */
const TEXT_FIELD = 'input:not([type="checkbox"]):not([type="radio"]), textarea, select, [contenteditable="true"]';
/** Arrows also move between a radio group's options (the kind switch). */
const ANY_FIELD = 'input, textarea, select, [contenteditable="true"]';
/** Enter belongs to these: a button or link clicks itself, a textarea breaks the line, an open dropdown picks. */
const OWNS_ENTER = 'textarea, button, a, [aria-expanded="true"]';

function QuickReviewBody({
    rows,
    context,
    onClose,
    showKeys,
}: {
    rows: BankImportRow[];
    context: RowsContext;
    onClose: () => void;
    showKeys: boolean;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [order] = useState(() => pendingOrder(rows));
    // null: every row of the walk is decided.
    const [index, setIndex] = useState<number | null>(() => (order.length > 0 ? 0 : null));
    const byId = useMemo(() => new Map(rows.map(r => [r.id, r])), [rows]);
    const options = useMemo(() => categoryOptions(context.categories), [context.categories]);

    const row = index == null ? undefined : byId.get(order[index]);
    const isPending = (id: number) => byId.get(id)?.status === 'PENDING';
    const done = order.filter(id => !isPending(id)).length;
    const alternatives =
        row && row.kind !== 'TRANSFER'
            ? row.suggestionAlternatives.filter(a => context.categoryIndex.has(a.categoryId)).slice(0, MAX_ALTERNATIVE_KEYS)
            : [];

    /** After a decision on `decided`: the next row still pending (wrapping around), or the end. */
    const advance = (decided: BankImportRow) => {
        if (index == null) return;
        setIndex(nextPendingIndex(order, index, id => id !== decided.id && isPending(id)));
    };

    const accept = () => {
        if (!row || context.readOnly) return;
        if (!canAccept(row)) {
            notifications.show({ message: t('bankImport.review.pickAccountFirst'), color: 'orange' });
            return;
        }
        context.actions.setStatus(row, 'ACCEPTED');
        advance(row);
    };

    const skip = () => {
        if (!row || context.readOnly) return;
        context.actions.setStatus(row, 'SKIPPED');
        advance(row);
    };

    const back = () => {
        if (order.length === 0) return;
        setIndex(index == null ? order.length - 1 : Math.max(0, index - 1));
    };

    const next = () => {
        if (index != null && index < order.length - 1) setIndex(index + 1);
    };

    const pick = (n: number) => {
        const alternative = alternatives[n];
        if (row && alternative) context.actions.setCategory(row, alternative.categoryId);
    };

    // --- Keyboard: Enter accepts, s skips, ←/→ move, 1–3 pick an alternative (Esc closes: the Modal's own) ---
    useEffect(() => {
        const onKey = (event: KeyboardEvent) => {
            if (event.defaultPrevented || event.ctrlKey || event.metaKey || event.altKey) return;
            const target = event.target instanceof HTMLElement ? event.target : null;
            const inTextField = target?.closest(TEXT_FIELD) != null;
            const inAnyField = target?.closest(ANY_FIELD) != null;
            switch (event.key) {
                case 'Enter':
                    if (target?.closest(OWNS_ENTER)) return;
                    event.preventDefault();
                    if (row) accept();
                    else onClose();
                    return;
                case 'ArrowLeft':
                    if (inAnyField) return;
                    event.preventDefault();
                    return back();
                case 'ArrowRight':
                    if (inAnyField) return;
                    event.preventDefault();
                    return next();
                case 's':
                case 'S':
                    if (inTextField || !row) return;
                    event.preventDefault();
                    return skip();
                case '1':
                case '2':
                case '3':
                    if (inTextField || !row) return;
                    event.preventDefault();
                    return pick(Number(event.key) - 1);
            }
        };
        document.addEventListener('keydown', onKey);
        return () => document.removeEventListener('keydown', onKey);
    });

    const progress = (
        <Stack gap={4}>
            <Group justify="space-between" gap="xs">
                <Text size="sm" fw={500}>
                    {row && index != null
                        ? t('bankImport.quick.position', { index: index + 1, total: order.length })
                        : t('bankImport.quick.title')}
                </Text>
                <Text size="xs" c="dimmed">
                    {t('bankImport.quick.reviewed', { done, total: order.length })}
                </Text>
            </Group>
            <Progress
                value={order.length === 0 ? 100 : (done / order.length) * 100}
                color="teal"
                aria-label={t('bankImport.quick.reviewed', { done, total: order.length })}
            />
        </Stack>
    );

    if (!row) {
        return (
            <Stack gap="md">
                {order.length > 0 && progress}
                <Text size="sm">{order.length === 0 ? t('bankImport.quick.nothing') : t('bankImport.quick.allDone')}</Text>
                <Group justify="space-between">
                    {order.length > 0 ? (
                        <Button variant="default" leftSection={<IconArrowLeft size={16} />} onClick={back}>
                            {t('bankImport.quick.back')}
                        </Button>
                    ) : (
                        <span />
                    )}
                    <Button data-autofocus onClick={onClose}>
                        {t('common.close')}
                    </Button>
                </Group>
            </Stack>
        );
    }

    const text = row.description ?? row.counterparty ?? '';
    const refusal = context.refused.get(row.id);
    const acceptable = canAccept(row);
    const unsure = row.suggestionUnsure && !row.userDecided && row.kind !== 'TRANSFER';

    return (
        <Stack gap="md">
            {progress}
            {unsure && (
                <Alert color="orange" variant="light" icon={<IconAlertTriangle size={18} />} title={t('bankImport.quick.unsureTitle')}>
                    <Text size="sm">{t('bankImport.quick.unsure')}</Text>
                </Alert>
            )}
            <Card
                withBorder
                padding="sm"
                style={unsure ? { borderColor: 'var(--mantine-color-orange-filled)' } : undefined}
            >
                <Group justify="space-between" align="flex-start" wrap="nowrap" gap="sm">
                    <Box miw={0} style={{ flex: 1 }}>
                        <Text size="xs" c="dimmed">
                            {fmt.date(row.date)} · {t('bankImport.review.rowNumber', { row: row.rowNumber })}
                        </Text>
                        <Text fw={600} style={{ overflowWrap: 'anywhere' }}>
                            {text || t('bankImport.review.noDescription')}
                        </Text>
                        {row.counterparty && row.description && (
                            <Text size="sm" c="dimmed" style={{ overflowWrap: 'anywhere' }}>
                                {row.counterparty}
                            </Text>
                        )}
                        {row.merchantCategory && (
                            <Text size="xs" c="dimmed" style={{ overflowWrap: 'anywhere' }}>
                                {row.merchantCategory}
                            </Text>
                        )}
                    </Box>
                    <Stack gap={4} align="flex-end">
                        <Text fw={700} fz="lg" c={gainColor(row.amount)} style={NUMERIC_CELL}>
                            {fmt.money(row.amount, row.currency)}
                        </Text>
                        {row.status !== 'PENDING' && (
                            <Badge color={ROW_STATUS_COLOR[row.status]} variant="light">
                                {t(`bankImport.rowStatus.${row.status}`)}
                            </Badge>
                        )}
                    </Stack>
                </Group>
                {row.possibleDuplicate && (
                    <Badge mt={6} size="sm" color="orange" variant="light" leftSection={<IconCopy size={12} />}>
                        {t('bankImport.review.possibleDuplicate')}
                    </Badge>
                )}
                {refusal && (
                    <Text size="xs" c="red" mt={6}>
                        {t('bankImport.review.refused', { reason: refusalText(t, refusal) })}
                    </Text>
                )}
            </Card>

            {!context.readOnly && (
                <>
                    <KindControl row={row} context={context} />
                    {row.kind === 'TRANSFER' ? (
                        <TransferAccountSelect row={row} context={context} />
                    ) : (
                        <Stack gap={6}>
                            <Group align="flex-end" gap="xs" wrap="nowrap">
                                <Select
                                    flex={1}
                                    label={t('bankImport.review.category')}
                                    placeholder={t('bankImport.review.noCategory')}
                                    data={options}
                                    value={row.categoryId == null ? null : String(row.categoryId)}
                                    onChange={value => context.actions.setCategory(row, value ? Number(value) : null)}
                                    searchable
                                    clearable
                                    nothingFoundMessage={t('bankImport.quick.noMatch')}
                                />
                                <Group pb={8} gap={4} wrap="nowrap">
                                    <SuggestionBadge row={row} context={context} size="sm" />
                                    <UnsureBadge row={row} size="sm" />
                                </Group>
                            </Group>
                            {alternatives.length > 0 && (
                                <Group gap={6} wrap="wrap" role="group" aria-label={t('bankImport.quick.alternatives')}>
                                    <Text size="xs" c="dimmed">
                                        {row.suggestionSource === 'JEV'
                                            ? t('bankImport.quick.alternatives')
                                            : t('bankImport.quick.guesses')}
                                    </Text>
                                    {alternatives.map((alternative, n) => {
                                        const info = context.categoryIndex.get(alternative.categoryId);
                                        if (!info) return null;
                                        const emoji = categoryEmoji(info);
                                        const chosen = row.categoryId === alternative.categoryId;
                                        return (
                                            <Button
                                                key={alternative.categoryId}
                                                size="compact-sm"
                                                radius="xl"
                                                variant={chosen ? 'filled' : 'light'}
                                                aria-pressed={chosen}
                                                onClick={() => pick(n)}
                                            >
                                                {showKeys ? `${n + 1} · ` : ''}
                                                {emoji ? `${emoji} ` : ''}
                                                {categoryPath(info)} · {fmt.fraction(alternative.probability, 0)}
                                            </Button>
                                        );
                                    })}
                                </Group>
                            )}
                        </Stack>
                    )}
                    <RememberField row={row} context={context} control="checkbox" />
                    <NoteAndTags row={row} context={context} />
                </>
            )}

            <Group justify="space-between" gap="xs" wrap="wrap">
                <Group gap="xs">
                    <Button
                        variant="default"
                        leftSection={<IconArrowLeft size={16} />}
                        onClick={back}
                        disabled={index === 0}
                        title={t('bankImport.quick.backKey')}
                    >
                        {t('bankImport.quick.back')}
                    </Button>
                    <Button
                        variant="default"
                        rightSection={<IconArrowRight size={16} />}
                        onClick={next}
                        disabled={index == null || index >= order.length - 1}
                        title={t('bankImport.quick.nextKey')}
                    >
                        {t('bankImport.quick.next')}
                    </Button>
                </Group>
                {!context.readOnly && (
                    <Group gap="xs">
                        <Button
                            variant="light"
                            color="gray"
                            leftSection={<IconPlayerSkipForward size={16} />}
                            onClick={skip}
                            title={t('bankImport.quick.skipKey')}
                        >
                            {t('bankImport.review.skip')}
                        </Button>
                        <Button
                            data-autofocus
                            color="teal"
                            leftSection={<IconCheck size={16} />}
                            onClick={accept}
                            disabled={!acceptable}
                            title={acceptable ? t('bankImport.quick.acceptKey') : t('bankImport.review.pickAccountFirst')}
                        >
                            {t('bankImport.review.accept')}
                        </Button>
                    </Group>
                )}
            </Group>
            {showKeys && (
                <Text size="xs" c="dimmed">
                    {t('bankImport.quick.keys')}
                </Text>
            )}
        </Stack>
    );
}
