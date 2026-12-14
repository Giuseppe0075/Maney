import { useEffect, useMemo, useState } from 'react';
import { ActionIcon, Badge, Box, Button, Collapse, Group, Modal, Progress, Stack, Text, TextInput, Tooltip } from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { notifications } from '@mantine/notifications';
import {
    IconAlertTriangle,
    IconArrowLeft,
    IconCheck,
    IconChevronDown,
    IconChevronRight,
    IconCopy,
    IconInfoCircle,
    IconKeyboard,
    IconPlayerSkipForward,
} from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { MAX_NOTE_LENGTH, type BankImportRow } from '../../types/bankImport';
import { canAccept, canRemember } from '../../utils/bankReview';
import { categoryEmoji, categoryPath } from '../../utils/categories';
import { gainColor, useFormat } from '../../utils/format';
import { moreOptionsCount, nextPendingIndex, pendingOrder, quickAlternatives, rowDetail } from '../../utils/jev';
import { NUMERIC_CELL } from '../charts/style';
import { CategoryPicker } from '../quickadd/CategoryPicker';
import { ROW_STATUS_COLOR, refusalText } from './labels';
import { KindControl, RememberField, SuggestionBadge, TagsField, TransferAccountSelect, type RowsContext } from './ReviewRows';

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
/** Arrows also move between a radio group's options (the kind switch, the subcategory chips). */
const ANY_FIELD = 'input, textarea, select, [contenteditable="true"]';
/** Enter belongs to these: a button or link clicks itself, a textarea breaks the line, an open dropdown picks. */
const OWNS_ENTER = 'textarea, button, a, [aria-expanded="true"]';
/**
 * ...except a toggle that is already on (the selected category tile, the chosen alternative): clicking it again would
 * clear the choice, so Enter accepts the row instead.
 */
const PRESSED = 'button[aria-pressed="true"]';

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
    const [moreOpen, setMoreOpen] = useState(false);
    const byId = useMemo(() => new Map(rows.map(r => [r.id, r])), [rows]);

    const row = index == null ? undefined : byId.get(order[index]);
    const isPending = (id: number) => byId.get(id)?.status === 'PENDING';
    const done = order.filter(id => !isPending(id)).length;
    const alternatives = row ? quickAlternatives(row, id => context.categoryIndex.has(id)) : [];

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
                case 'Enter': {
                    const owner = target?.closest(OWNS_ENTER);
                    if (owner && !owner.matches(PRESSED)) return;
                    event.preventDefault();
                    if (row) accept();
                    else onClose();
                    return;
                }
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

    // One slim line: where the walk is, how much of it is decided, and the shortcuts (desktop) in a tooltip.
    const progress = (
        <Group gap="sm" wrap="nowrap">
            <Text size="xs" c="dimmed" style={{ ...NUMERIC_CELL, whiteSpace: 'nowrap' }}>
                {t('bankImport.quick.position', { index: row && index != null ? index + 1 : done, total: order.length })}
            </Text>
            <Progress
                flex={1}
                size="sm"
                value={order.length === 0 ? 100 : (done / order.length) * 100}
                color="teal"
                aria-label={t('bankImport.quick.reviewed', { done, total: order.length })}
            />
            {showKeys && (
                <Tooltip label={t('bankImport.quick.keys')} multiline w={280} position="bottom-end">
                    <ActionIcon variant="subtle" color="gray" size="sm" aria-label={t('bankImport.quick.keys')}>
                        <IconKeyboard size={16} />
                    </ActionIcon>
                </Tooltip>
            )}
        </Group>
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

    const acceptable = canAccept(row);
    const unsure = row.suggestionUnsure && !row.userDecided && row.kind !== 'TRANSFER';
    const rememberShown = canRemember(row) && row.categoryId != null && context.categoryIndex.has(row.categoryId);
    const rememberTicked = rememberShown && (context.remembered.has(row.id) || context.rememberOn.has(row.id));
    const moreCount = moreOptionsCount(row.tags, rememberTicked);

    return (
        <Stack gap="md">
            {progress}
            <RowSummary row={row} context={context} unsure={unsure} />

            {!context.readOnly && (
                <>
                    <KindControl row={row} context={context} fullWidth />
                    {row.kind === 'TRANSFER' ? (
                        <TransferAccountSelect row={row} context={context} />
                    ) : (
                        <Stack gap={6}>
                            <Group gap={6} wrap="nowrap">
                                <Text size="sm" fw={500}>
                                    {t('bankImport.review.category')}
                                </Text>
                                <SuggestionBadge row={row} context={context} />
                            </Group>
                            {alternatives.length > 0 && (
                                <Group gap={6} wrap="wrap" role="group" aria-label={t('bankImport.quick.alternatives')}>
                                    <Text size="xs" c="dimmed">
                                        {row.suggestionSource === 'JEV' ? t('bankImport.quick.alternatives') : t('bankImport.quick.guesses')}
                                    </Text>
                                    {alternatives.map((alternative, n) => {
                                        const info = context.categoryIndex.get(alternative.categoryId);
                                        if (!info) return null;
                                        const emoji = categoryEmoji(info);
                                        const chosen = row.categoryId === alternative.categoryId;
                                        return (
                                            <Button
                                                key={alternative.categoryId}
                                                size="compact-xs"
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
                            <CategoryPicker
                                label={null}
                                categories={context.categories}
                                usage={context.usage}
                                value={row.categoryId}
                                onChange={id => context.actions.setCategory(row, id)}
                            />
                        </Stack>
                    )}
                    <TextInput
                        label={t('bankImport.review.note')}
                        placeholder={row.description ?? undefined}
                        maxLength={MAX_NOTE_LENGTH}
                        value={row.note ?? ''}
                        onChange={event => context.actions.change(row, { note: event.currentTarget.value || null })}
                    />
                    <Box>
                        <Button
                            variant="subtle"
                            color="gray"
                            size="compact-sm"
                            leftSection={moreOpen ? <IconChevronDown size={14} /> : <IconChevronRight size={14} />}
                            rightSection={
                                moreCount > 0 ? (
                                    <Badge size="xs" circle variant="filled">
                                        {moreCount}
                                    </Badge>
                                ) : undefined
                            }
                            aria-expanded={moreOpen}
                            onClick={() => setMoreOpen(o => !o)}
                        >
                            {t('bankImport.quick.moreOptions')}
                        </Button>
                        <Collapse expanded={moreOpen}>
                            <Stack gap="sm" pt="xs">
                                <TagsField
                                    data={context.tags.map(tag => tag.name)}
                                    value={row.tags}
                                    onChange={tags => context.actions.change(row, { tags })}
                                />
                                <RememberField row={row} context={context} control="checkbox" />
                            </Stack>
                        </Collapse>
                    </Box>
                </>
            )}

            {/* Sticky so the decision stays in reach under a long category grid (the full-screen modal on a phone). */}
            <Box pos="sticky" bottom={0} py="xs" style={{ background: 'var(--mantine-color-body)', zIndex: 1 }}>
                <Group justify="space-between" gap="xs" wrap="nowrap">
                    <Button
                        variant="default"
                        leftSection={<IconArrowLeft size={16} />}
                        onClick={back}
                        disabled={index === 0}
                        title={t('bankImport.quick.backKey')}
                    >
                        {t('bankImport.quick.back')}
                    </Button>
                    {!context.readOnly && (
                        <Group gap="xs" wrap="nowrap">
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
            </Box>
        </Stack>
    );
}

/**
 * The row in brief: description and amount, one dimmed line (date · kind of merchant or counterparty), and only when
 * they apply: "Jev isn't sure", possible duplicate, the save refusal. An orange edge marks a row Jev isn't sure about.
 */
function RowSummary({ row, context, unsure }: { row: BankImportRow; context: RowsContext; unsure: boolean }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const text = row.description ?? row.counterparty ?? '';
    const detail = rowDetail(row);
    const refusal = context.refused.get(row.id);
    return (
        <Box
            pl="sm"
            style={{
                borderLeft: `3px solid ${unsure ? 'var(--mantine-color-orange-filled)' : 'var(--mantine-color-default-border)'}`,
            }}
        >
            <Group justify="space-between" align="flex-start" wrap="nowrap" gap="sm">
                <Box miw={0} style={{ flex: 1 }}>
                    <Text fw={600} style={{ overflowWrap: 'anywhere' }}>
                        {text || t('bankImport.review.noDescription')}
                    </Text>
                    <Text size="xs" c="dimmed" style={{ overflowWrap: 'anywhere' }}>
                        {fmt.date(row.date)}
                        {detail ? ` · ${detail}` : ''}
                    </Text>
                </Box>
                <Stack gap={4} align="flex-end">
                    <Text fw={700} fz="xl" lh={1.2} c={gainColor(row.amount)} style={{ ...NUMERIC_CELL, whiteSpace: 'nowrap' }}>
                        {fmt.money(row.amount, row.currency)}
                    </Text>
                    {row.status !== 'PENDING' && (
                        <Badge size="sm" color={ROW_STATUS_COLOR[row.status]} variant="light">
                            {t(`bankImport.rowStatus.${row.status}`)}
                        </Badge>
                    )}
                </Stack>
            </Group>
            {unsure && (
                <Group gap={4} mt={4} wrap="nowrap">
                    <IconAlertTriangle size={14} color="var(--mantine-color-orange-filled)" aria-hidden style={{ flexShrink: 0 }} />
                    <Text size="xs" c="orange">
                        {t('bankImport.quick.unsureShort')}
                    </Text>
                    <Tooltip label={t('bankImport.quick.unsure')} multiline w={280} events={{ hover: true, focus: true, touch: true }}>
                        <ActionIcon variant="transparent" color="orange" size="xs" aria-label={t('bankImport.quick.unsure')}>
                            <IconInfoCircle size={14} />
                        </ActionIcon>
                    </Tooltip>
                </Group>
            )}
            {row.possibleDuplicate && (
                <Badge mt={4} size="xs" color="orange" variant="light" leftSection={<IconCopy size={10} />}>
                    {t('bankImport.review.possibleDuplicate')}
                </Badge>
            )}
            {refusal && (
                <Text size="xs" c="red" mt={4}>
                    {t('bankImport.review.refused', { reason: refusalText(t, refusal) })}
                </Text>
            )}
        </Box>
    );
}
