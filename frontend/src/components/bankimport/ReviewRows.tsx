import { useCallback, useEffect, useRef, useState, type ChangeEvent, type KeyboardEvent, type MouseEvent, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import {
    ActionIcon,
    Alert,
    Anchor,
    Badge,
    Box,
    Button,
    Card,
    Checkbox,
    Group,
    SegmentedControl,
    Select,
    SimpleGrid,
    Stack,
    Switch,
    Table,
    TagsInput,
    Text,
    TextInput,
    Tooltip,
} from '@mantine/core';
import { IconCheck, IconCopy, IconPlayerSkipForward, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { bankImportsApi } from '../../api/bankImports';
import { transactionsApi } from '../../api/transactions';
import { useLoad } from '../../hooks/useLoad';
import { MAX_NOTE_LENGTH, MAX_TAG_LENGTH, MAX_TAGS, type BankImportRow, type RowStatus } from '../../types/bankImport';
import type { Account, Category, Tag } from '../../types/ledger';
import { canAccept, canRemember, kindsFor, splitTooLongTags, type RowChange } from '../../utils/bankReview';
import type { RowRefusal } from '../../utils/reviewSaver';
import { categoryEmoji, categoryPath, type CategoryInfo } from '../../utils/categories';
import { isSure, isUnsure } from '../../utils/jev';
import { gainColor, useFormat } from '../../utils/format';
import { kindColor } from '../../utils/kinds';
import { NUMERIC_CELL } from '../charts/style';
import { PATHS } from '../layout/nav';
import { CategoryPicker } from '../quickadd/CategoryPicker';
import { ROW_STATUS_COLOR, refusalText, rowDomId } from './labels';

export interface RowActions {
    setStatus: (row: BankImportRow, status: RowStatus) => void;
    change: (row: BankImportRow, change: RowChange) => void;
    setCategory: (row: BankImportRow, categoryId: number | null) => void;
    setRemember: (row: BankImportRow, on: boolean) => void;
    /** Drops the row's local edit (after a refusal): it shows the saved state again. */
    revert: (row: BankImportRow) => void;
}

export interface RowsContext {
    readOnly: boolean;
    account: Account | undefined;
    /** Accounts a transfer of this import can go to: same currency, not this one, not archived. */
    transferAccounts: Account[];
    accounts: Account[];
    categories: Category[];
    categoryIndex: Map<number, CategoryInfo>;
    usage: Record<number, number>;
    tags: Tag[];
    refused: ReadonlyMap<number, RowRefusal>;
    remembered: ReadonlySet<number>;
    rememberOn: ReadonlySet<number>;
    categoryTouched: ReadonlySet<number>;
    highlighted: ReadonlySet<number>;
    actions: RowActions;
}

interface ListProps {
    rows: BankImportRow[];
    selectedId: number | null;
    editorOpen: boolean;
    /** Bumped to move the focus to the category picker of the open editor. */
    focusCategory: number;
    onSelect: (id: number) => void;
    onToggle: (id: number) => void;
    context: RowsContext;
}


/** Clicks on controls inside a row must not also toggle its editor. */
const fromControl = (event: MouseEvent | KeyboardEvent) =>
    (event.target as HTMLElement).closest('button, a, input, textarea, [role="switch"], [role="option"]') !== null;

/** The desktop table: one line per row, the editor opens below the selected one. */
export function ReviewTable({ rows, selectedId, editorOpen, focusCategory, onSelect, onToggle, context }: ListProps) {
    const { t } = useTranslation();
    const fmt = useFormat();
    return (
        <Table.ScrollContainer minWidth={900}>
            <Table verticalSpacing={6} highlightOnHover aria-label={t('bankImport.review.tableLabel')}>
                <Table.Thead>
                    <Table.Tr>
                        <Table.Th w={110}>{t('bankImport.review.date')}</Table.Th>
                        <Table.Th>{t('bankImport.review.description')}</Table.Th>
                        <Table.Th style={NUMERIC_CELL} ta="right">
                            {t('bankImport.review.amount')}
                        </Table.Th>
                        <Table.Th w={130}>{t('bankImport.review.kind')}</Table.Th>
                        <Table.Th>{t('bankImport.review.category')}</Table.Th>
                        <Table.Th w={170}>{t('bankImport.review.status')}</Table.Th>
                    </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                    {rows.map(row => {
                        const selected = row.id === selectedId;
                        return [
                            <Table.Tr
                                key={row.id}
                                id={rowDomId(row.id)}
                                data-bank-row
                                tabIndex={0}
                                aria-selected={selected}
                                aria-expanded={selected && editorOpen}
                                onClick={event => {
                                    if (fromControl(event)) return onSelect(row.id);
                                    onToggle(row.id);
                                }}
                                style={{
                                    cursor: 'pointer',
                                    background: rowBackground(row, selected, context),
                                    outline: selected ? '2px solid var(--mantine-primary-color-filled)' : undefined,
                                    outlineOffset: -2,
                                    opacity: row.status === 'SKIPPED' || row.status === 'DUPLICATE' ? 0.7 : undefined,
                                }}
                            >
                                <Table.Td style={{ ...NUMERIC_CELL, boxShadow: isUnsure(row) ? UNSURE_MARK : undefined }}>
                                    <Text size="sm">{fmt.date(row.date)}</Text>
                                    <Text size="xs" c="dimmed">
                                        {t('bankImport.review.rowNumber', { row: row.rowNumber })}
                                    </Text>
                                </Table.Td>
                                <Table.Td maw={360}>
                                    <Description row={row} context={context} />
                                </Table.Td>
                                <Table.Td style={NUMERIC_CELL} ta="right">
                                    <Amount row={row} />
                                </Table.Td>
                                <Table.Td>
                                    <Text size="sm">{t(`kinds.${row.kind}`)}</Text>
                                </Table.Td>
                                <Table.Td>
                                    <CategoryCell row={row} context={context} />
                                </Table.Td>
                                <Table.Td>
                                    <StatusControls row={row} context={context} />
                                </Table.Td>
                            </Table.Tr>,
                            selected && editorOpen && (
                                <Table.Tr key={`${row.id}-editor`} style={{ background: 'var(--mantine-color-default-hover)' }}>
                                    <Table.Td colSpan={6} p="md">
                                        <RowEditor row={row} context={context} focusCategory={focusCategory} />
                                    </Table.Td>
                                </Table.Tr>
                            ),
                        ];
                    })}
                </Table.Tbody>
            </Table>
        </Table.ScrollContainer>
    );
}

/** The mobile list: a card per row, the editor opens inside the selected card. */
export function ReviewCards({ rows, selectedId, editorOpen, focusCategory, onSelect, onToggle, context }: ListProps) {
    const { t } = useTranslation();
    const fmt = useFormat();
    return (
        <Stack gap="xs" aria-label={t('bankImport.review.tableLabel')}>
            {rows.map(row => {
                const selected = row.id === selectedId;
                return (
                    <Card
                        key={row.id}
                        id={rowDomId(row.id)}
                        data-bank-row
                        withBorder
                        padding="sm"
                        tabIndex={0}
                        aria-expanded={selected && editorOpen}
                        onClick={event => {
                            if (fromControl(event)) return onSelect(row.id);
                            onToggle(row.id);
                        }}
                        style={{
                            cursor: 'pointer',
                            background: rowBackground(row, selected, context),
                            borderColor: selected ? 'var(--mantine-primary-color-filled)' : undefined,
                            boxShadow: isUnsure(row) ? UNSURE_MARK : undefined,
                        }}
                    >
                        <Stack gap={6}>
                            <Group justify="space-between" wrap="nowrap" align="flex-start" gap="xs">
                                <Box miw={0} style={{ flex: 1 }}>
                                    <Text size="xs" c="dimmed">
                                        {fmt.date(row.date)} · {t('bankImport.review.rowNumber', { row: row.rowNumber })} ·{' '}
                                        {t(`kinds.${row.kind}`)}
                                    </Text>
                                    <Description row={row} context={context} />
                                </Box>
                                <Amount row={row} />
                            </Group>
                            <Group justify="space-between" wrap="nowrap" gap="xs">
                                <Box miw={0} style={{ flex: 1 }}>
                                    <CategoryCell row={row} context={context} />
                                </Box>
                                <StatusControls row={row} context={context} />
                            </Group>
                            {selected && editorOpen && (
                                <Box pt="xs" style={{ borderTop: '1px solid var(--mantine-color-default-border)', cursor: 'auto' }}>
                                    <RowEditor row={row} context={context} focusCategory={focusCategory} />
                                </Box>
                            )}
                        </Stack>
                    </Card>
                );
            })}
        </Stack>
    );
}

function rowBackground(row: BankImportRow, selected: boolean, context: RowsContext): string | undefined {
    if (context.highlighted.has(row.id)) return 'var(--mantine-color-orange-light)';
    if (context.refused.has(row.id)) return 'var(--mantine-color-red-light)';
    if (selected) return 'var(--mantine-primary-color-light)';
    return undefined;
}

function Amount({ row }: { row: BankImportRow }) {
    const fmt = useFormat();
    return (
        <Text size="sm" fw={600} c={gainColor(row.amount)} style={NUMERIC_CELL}>
            {fmt.signedMoney(row.amount, row.currency)}
        </Text>
    );
}

function Description({ row, context }: { row: BankImportRow; context: RowsContext }) {
    const { t } = useTranslation();
    const text = row.description ?? row.counterparty ?? '';
    const refusal = context.refused.get(row.id);
    return (
        <Stack gap={2} miw={0}>
            <Text size="sm" fw={500} lineClamp={2} title={text}>
                {text || t('bankImport.review.noDescription')}
            </Text>
            {row.counterparty && row.description && (
                <Text size="xs" c="dimmed" truncate>
                    {row.counterparty}
                </Text>
            )}
            {row.merchantCategory && (
                <Text size="xs" c="dimmed" truncate title={row.merchantCategory}>
                    {row.merchantCategory}
                </Text>
            )}
            {row.note && (
                <Text size="xs" c="dimmed" fs="italic" truncate>
                    {t('bankImport.review.notePrefix', { note: row.note })}
                </Text>
            )}
            <Group gap={4}>
                {row.possibleDuplicate && (
                    <Badge size="xs" color="orange" variant="light" leftSection={<IconCopy size={10} />}>
                        {t('bankImport.review.possibleDuplicate')}
                    </Badge>
                )}
                {row.status === 'DUPLICATE' && (
                    <Badge size="xs" color="orange" variant="outline">
                        {t('bankImport.review.alreadyImported')}
                    </Badge>
                )}
                {context.highlighted.has(row.id) && (
                    <Badge size="xs" color="orange" variant="filled">
                        {t('bankImport.review.justMarked')}
                    </Badge>
                )}
                {row.tags.map(tag => (
                    <Badge key={tag} size="xs" variant="default">
                        #{tag}
                    </Badge>
                ))}
            </Group>
            {refusal && (
                <Text size="xs" c="red">
                    {t('bankImport.review.refused', { reason: refusalText(t, refusal) })}
                </Text>
            )}
        </Stack>
    );
}

function CategoryCell({ row, context }: { row: BankImportRow; context: RowsContext }) {
    const { t } = useTranslation();
    if (row.kind === 'TRANSFER') {
        const other = context.accounts.find(a => a.id === row.transferAccountId);
        if (other) {
            return (
                <Text size="sm">
                    {row.amount < 0
                        ? t('bankImport.review.transferTo', { name: other.name })
                        : t('bankImport.review.transferFrom', { name: other.name })}
                </Text>
            );
        }
        return (
            <Text size="sm" c={context.readOnly ? 'dimmed' : 'red'}>
                {t('bankImport.review.pickAccount')}
            </Text>
        );
    }
    const info = row.categoryId == null ? undefined : context.categoryIndex.get(row.categoryId);
    if (!info) {
        return (
            <Group gap={6} wrap="nowrap" miw={0}>
                <Text size="sm" c="dimmed">
                    {t('bankImport.review.noCategory')}
                </Text>
                <UnsureBadge row={row} />
            </Group>
        );
    }
    return (
        <Group gap={6} wrap="nowrap" miw={0}>
            <Text size="sm" truncate>
                {categoryEmoji(info) ? `${categoryEmoji(info)} ` : ''}
                {categoryPath(info)}
            </Text>
            <SuggestionBadge row={row} context={context} />
            <UnsureBadge row={row} />
        </Group>
    );
}

/** An inner orange stripe on the left edge of a row Jev isn't sure about, while it waits for a decision. */
const UNSURE_MARK = 'inset 4px 0 0 var(--mantine-color-orange-filled)';

/** "Unsure": Jev answered the row but isn't sure, so the user decides it (and the choice won't teach Jev). */
export function UnsureBadge({ row, size = 'xs' }: { row: BankImportRow; size?: 'xs' | 'sm' }) {
    const { t } = useTranslation();
    if (!row.suggestionUnsure || row.userDecided || row.kind === 'TRANSFER') return null;
    return (
        <Tooltip label={t('bankImport.review.unsureHint')} multiline w={260}>
            <Badge size={size} variant="light" color="orange" style={{ flexShrink: 0 }}>
                {t('bankImport.review.unsure')}
            </Badge>
        </Tooltip>
    );
}

/**
 * Where the row's category came from (rule, history, or "Jev 87%": green when Jev is sure, yellow otherwise). Nothing
 * once the user picked the category (in this visit) or decided the row (`userDecided`), or when the row has none.
 */
export function SuggestionBadge({ row, context, size = 'xs' }: { row: BankImportRow; context: RowsContext; size?: 'xs' | 'sm' }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const source = row.suggestionSource;
    if (context.categoryTouched.has(row.id) || row.userDecided || row.categoryId == null || !source || source === 'NONE') return null;
    if (source === 'JEV') {
        const percent = fmt.fraction(row.suggestionProbability, 0);
        const sure = isSure(row);
        return (
            <Tooltip
                label={t(sure ? 'bankImport.review.suggestedHint.JEV_SURE' : 'bankImport.review.suggestedHint.JEV', {
                    percent,
                    fit: fmt.fraction(row.suggestionFit, 0),
                })}
                multiline
                w={260}
            >
                <Badge size={size} variant="light" color={sure ? 'green' : 'yellow'} style={{ flexShrink: 0 }}>
                    {t('bankImport.review.suggested.JEV', { percent })}
                </Badge>
            </Tooltip>
        );
    }
    return (
        <Tooltip label={t(`bankImport.review.suggestedHint.${source}`)}>
            <Badge size={size} variant="light" color="gray" style={{ flexShrink: 0 }}>
                {t(`bankImport.review.suggested.${source}`)}
            </Badge>
        </Tooltip>
    );
}

function StatusControls({ row, context }: { row: BankImportRow; context: RowsContext }) {
    const { t } = useTranslation();
    const badge = (
        <Badge color={ROW_STATUS_COLOR[row.status]} variant="light" style={{ flexShrink: 0 }}>
            {t(`bankImport.rowStatus.${row.status}`)}
        </Badge>
    );
    if (context.readOnly) return badge;
    const acceptable = canAccept(row);
    return (
        <Group gap={4} wrap="nowrap" justify="flex-end">
            {badge}
            <Tooltip label={acceptable ? t('bankImport.review.acceptKey') : t('bankImport.review.pickAccountFirst')}>
                <ActionIcon
                    variant={row.status === 'ACCEPTED' ? 'filled' : 'default'}
                    color="teal"
                    aria-pressed={row.status === 'ACCEPTED'}
                    aria-label={t('bankImport.review.acceptRow', { row: row.rowNumber })}
                    disabled={!acceptable}
                    onClick={() => context.actions.setStatus(row, 'ACCEPTED')}
                >
                    <IconCheck size={16} />
                </ActionIcon>
            </Tooltip>
            <Tooltip label={t('bankImport.review.skipKey')}>
                <ActionIcon
                    variant={row.status === 'SKIPPED' ? 'filled' : 'default'}
                    color="gray"
                    aria-pressed={row.status === 'SKIPPED'}
                    aria-label={t('bankImport.review.skipRow', { row: row.rowNumber })}
                    onClick={() => context.actions.setStatus(row, 'SKIPPED')}
                >
                    <IconPlayerSkipForward size={16} />
                </ActionIcon>
            </Tooltip>
        </Group>
    );
}

/**
 * A row's tags. Typing stops at the API's limit per tag and says so instead of cutting silently; a pasted tag over
 * the limit is left out with the same message.
 */
export function TagsField({ data, value, onChange }: { data: string[]; value: string[]; onChange: (tags: string[]) => void }) {
    const { t } = useTranslation();
    const [search, setSearch] = useState('');
    const [refused, setRefused] = useState(false);
    const full = search.length >= MAX_TAG_LENGTH;
    return (
        <TagsInput
            label={t('quickAdd.tags')}
            data={data}
            value={value}
            onChange={tags => {
                const { kept, tooLong } = splitTooLongTags(tags);
                setRefused(tooLong.length > 0);
                if (kept.length !== value.length || kept.some((tag, i) => tag !== value[i])) onChange(kept);
            }}
            searchValue={search}
            onSearchChange={next => {
                setSearch(next);
                if (next !== '') setRefused(false);
            }}
            maxTags={MAX_TAGS}
            maxLength={MAX_TAG_LENGTH}
            error={full || refused ? t('bankImport.review.tagTooLong', { count: MAX_TAG_LENGTH }) : undefined}
            clearable
        />
    );
}

/**
 * Expense, income or transfer (only the kinds that fit the amount's sign). `fullWidth`: as wide as its container and
 * coloured like the quick-add form's switch.
 */
export function KindControl({ row, context, fullWidth = false }: { row: BankImportRow; context: RowsContext; fullWidth?: boolean }) {
    const { t } = useTranslation();
    return (
        <SegmentedControl
            size={fullWidth ? 'sm' : 'xs'}
            fullWidth={fullWidth}
            color={fullWidth ? kindColor(row.kind) : undefined}
            value={row.kind}
            onChange={value => context.actions.change(row, { kind: value as BankImportRow['kind'] })}
            data={kindsFor(row.amount).map(kind => ({ value: kind, label: t(`kinds.${kind}`) }))}
            style={fullWidth ? undefined : { alignSelf: 'flex-start' }}
            aria-label={t('bankImport.review.kind')}
        />
    );
}

/** The other account of a transfer row. */
export function TransferAccountSelect({ row, context }: { row: BankImportRow; context: RowsContext }) {
    const { t } = useTranslation();
    return (
        <Select
            label={row.amount < 0 ? t('bankImport.review.transferToLabel') : t('bankImport.review.transferFromLabel')}
            placeholder={t('bankImport.review.pickAccount')}
            description={t('bankImport.review.transferHint')}
            data={context.transferAccounts.map(a => ({ value: String(a.id), label: a.name }))}
            value={row.transferAccountId == null ? null : String(row.transferAccountId)}
            onChange={value => context.actions.change(row, { transferAccountId: value ? Number(value) : null })}
            error={row.transferAccountId == null && row.status === 'ACCEPTED' ? t('bankImport.review.pickAccountFirst') : undefined}
            maw={360}
        />
    );
}

/**
 * "Remember merchant → category" for a row that can be remembered (an expense or income with a category and a
 * merchant); nothing otherwise. Once saved it stays on and disabled.
 */
export function RememberField({ row, context, control = 'switch' }: { row: BankImportRow; context: RowsContext; control?: 'switch' | 'checkbox' }) {
    const { t } = useTranslation();
    const category = row.categoryId == null ? undefined : context.categoryIndex.get(row.categoryId);
    if (!canRemember(row) || !category) return null;
    const saved = context.remembered.has(row.id);
    const props = {
        checked: saved || context.rememberOn.has(row.id),
        disabled: saved,
        onChange: (event: ChangeEvent<HTMLInputElement>) => context.actions.setRemember(row, event.currentTarget.checked),
        label: t('bankImport.review.remember', { merchant: row.merchant, category: categoryPath(category) }),
        description: saved ? t('bankImport.review.remembered') : t('bankImport.review.rememberHint'),
    };
    return control === 'checkbox' ? <Checkbox {...props} /> : <Switch {...props} />;
}

/** The row's note and tags. */
export function NoteAndTags({ row, context }: { row: BankImportRow; context: RowsContext }) {
    const { t } = useTranslation();
    return (
        <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="sm">
            <TextInput
                label={t('bankImport.review.note')}
                placeholder={row.description ?? undefined}
                description={t('bankImport.review.noteHint')}
                maxLength={MAX_NOTE_LENGTH}
                value={row.note ?? ''}
                onChange={event => context.actions.change(row, { note: event.currentTarget.value || null })}
            />
            <TagsField data={context.tags.map(tag => tag.name)} value={row.tags} onChange={tags => context.actions.change(row, { tags })} />
        </SimpleGrid>
    );
}

/** Everything about one row: what it may repeat, kind, category or other account, note, tags, accept/skip. */
function RowEditor({ row, context, focusCategory }: { row: BankImportRow; context: RowsContext; focusCategory: number }) {
    const { t } = useTranslation();
    const pickerRef = useRef<HTMLDivElement>(null);
    const { actions, readOnly } = context;

    useEffect(() => {
        if (focusCategory > 0) pickerRef.current?.querySelector<HTMLElement>('button, input')?.focus();
    }, [focusCategory]);

    const refusal = context.refused.get(row.id);
    const showRemember = !readOnly && canRemember(row) && (context.categoryTouched.has(row.id) || context.rememberOn.has(row.id));

    return (
        <Stack gap="sm" onClick={event => event.stopPropagation()}>
            <MatchInfo row={row} />
            {refusal && (
                <Alert color="red" variant="light" p="xs">
                    <Group justify="space-between" gap="xs" wrap="wrap">
                        <Text size="sm">{t('bankImport.review.refused', { reason: refusalText(t, refusal) })}</Text>
                        {!readOnly && (
                            <Button size="compact-xs" variant="subtle" color="red" onClick={() => actions.revert(row)}>
                                {t('bankImport.review.revert')}
                            </Button>
                        )}
                    </Group>
                </Alert>
            )}
            {readOnly ? (
                <ReadOnlyDetails row={row} context={context} />
            ) : (
                <>
                    <KindControl row={row} context={context} />
                    {row.kind === 'TRANSFER' ? (
                        <TransferAccountSelect row={row} context={context} />
                    ) : (
                        <div ref={pickerRef} style={{ maxWidth: 720 }}>
                            <CategoryPicker
                                categories={context.categories}
                                usage={context.usage}
                                value={row.categoryId}
                                onChange={id => actions.setCategory(row, id)}
                            />
                        </div>
                    )}
                    {showRemember && <RememberField row={row} context={context} />}
                    <NoteAndTags row={row} context={context} />
                    <Group gap="xs">
                        <Button
                            size="xs"
                            color="teal"
                            variant={row.status === 'ACCEPTED' ? 'filled' : 'light'}
                            leftSection={<IconCheck size={14} />}
                            disabled={!canAccept(row)}
                            onClick={() => actions.setStatus(row, 'ACCEPTED')}
                        >
                            {t('bankImport.review.accept')}
                        </Button>
                        <Button
                            size="xs"
                            color="gray"
                            variant={row.status === 'SKIPPED' ? 'filled' : 'light'}
                            leftSection={<IconX size={14} />}
                            onClick={() => actions.setStatus(row, 'SKIPPED')}
                        >
                            {t('bankImport.review.skip')}
                        </Button>
                    </Group>
                </>
            )}
        </Stack>
    );
}

function ReadOnlyDetails({ row, context }: { row: BankImportRow; context: RowsContext }) {
    const { t } = useTranslation();
    return (
        <Stack gap={4}>
            {row.note && <Text size="sm">{t('bankImport.review.notePrefix', { note: row.note })}</Text>}
            {row.transactionId != null && (
                <Text size="sm" c="dimmed">
                    {t('bankImport.review.booked')}{' '}
                    <Anchor component={Link} to={PATHS.transactions} size="sm">
                        {t('nav.transactions')}
                    </Anchor>
                </Text>
            )}
            {row.transactionId == null && context.readOnly && (
                <Text size="sm" c="dimmed">
                    {t('bankImport.review.notBooked')}
                </Text>
            )}
        </Stack>
    );
}

/** What a possible or certain duplicate matches: a ledger transaction, or a row of another import in review. */
function MatchInfo({ row }: { row: BankImportRow }) {
    const { t } = useTranslation();
    if (row.duplicateOf == null && row.otherSideImportId == null) return null;
    const title =
        row.status === 'DUPLICATE'
            ? t('bankImport.match.duplicateTitle')
            : row.otherSideImportId != null
              ? t('bankImport.match.otherSideTitle')
              : t('bankImport.match.handEnteredTitle');
    return (
        <Alert color="orange" variant="light" p="xs" title={title}>
            <Stack gap={4}>
                {row.duplicateOf != null && <TransactionMatch id={row.duplicateOf} />}
                {row.otherSideImportId != null && row.otherSideRowId != null && (
                    <OtherSideMatch importId={row.otherSideImportId} rowId={row.otherSideRowId} />
                )}
                <Text size="xs" c="dimmed">
                    {row.status === 'DUPLICATE' ? t('bankImport.match.duplicateAdvice') : t('bankImport.match.skipAdvice')}
                </Text>
            </Stack>
        </Alert>
    );
}

function MatchLine({ children }: { children: ReactNode }) {
    return (
        <Text size="sm" style={{ overflowWrap: 'anywhere' }}>
            {children}
        </Text>
    );
}

function TransactionMatch({ id }: { id: number }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const load = useCallback(() => transactionsApi.get(id), [id]);
    const { data, error } = useLoad(load);
    if (error) return <MatchLine>{t('bankImport.match.transaction', { id })}</MatchLine>;
    if (!data) return <MatchLine>{t('common.loading')}</MatchLine>;
    return (
        <MatchLine>
            {[fmt.date(data.date), t(`kinds.${data.kind}`), fmt.money(data.amount, data.currency), data.note]
                .filter(Boolean)
                .join(' · ')}
        </MatchLine>
    );
}

function OtherSideMatch({ importId, rowId }: { importId: number; rowId: number }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const load = useCallback(() => bankImportsApi.get(importId), [importId]);
    const { data, error } = useLoad(load);
    const other = data?.rows.find(r => r.id === rowId);
    const link = (
        <Anchor component={Link} to={`${PATHS.bankImport}/${importId}`} size="sm">
            {t('bankImport.match.openImport')}
        </Anchor>
    );
    if (error || (data && !other)) return <MatchLine>{link}</MatchLine>;
    if (!data || !other) return <MatchLine>{t('common.loading')}</MatchLine>;
    return (
        <MatchLine>
            {t('bankImport.match.otherRow', { row: other.rowNumber, file: data.fileName ?? `#${importId}` })}:{' '}
            {[fmt.date(other.date), fmt.signedMoney(other.amount, other.currency), other.description].filter(Boolean).join(' · ')}{' '}
            · {link}
        </MatchLine>
    );
}

