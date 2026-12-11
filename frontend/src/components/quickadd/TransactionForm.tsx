import { useRef, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import {
    Alert,
    Badge,
    Box,
    Button,
    Checkbox,
    Chip,
    Group,
    SegmentedControl,
    Select,
    Stack,
    TagsInput,
    Text,
    TextInput,
    Tooltip,
} from '@mantine/core';
import { DatePickerInput } from '@mantine/dates';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import { IconCalendar, IconCheck, IconRepeat, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { transactionsApi } from '../../api/transactions';
import { useData } from '../../context/data';
import { useFormError } from '../../hooks/useApiError';
import { visibleNote, type Account, type Transaction, type TransactionKind, type TransactionRequest } from '../../types/ledger';
import type { MakeRecurringState } from '../../types/planning';
import { indexCategories } from '../../utils/categories';
import { MONEY_DECIMALS, addDays, parseDecimal, today, useFormat } from '../../utils/format';
import { isRecurringKind } from '../../utils/planning';
import { PATHS } from '../layout/nav';
import { CategoryPicker } from './CategoryPicker';

type FormKind = Extract<TransactionKind, 'EXPENSE' | 'INCOME' | 'TRANSFER' | 'ADJUSTMENT'>;

const LAST_ACCOUNT_KEY = 'maney.quickAdd.account';
const LAST_TRANSFER_TO_KEY = 'maney.quickAdd.transferTo';
const ADD_ANOTHER_KEY = 'maney.quickAdd.addAnother';

function readStorage(key: string): string | null {
    try {
        return localStorage.getItem(key);
    } catch {
        return null;
    }
}

function writeStorage(key: string, value: string) {
    try {
        localStorage.setItem(key, value);
    } catch {
        // Private mode: nothing to remember.
    }
}

/** The account to preselect: the remembered one if still usable, else the first open checking account, else any. */
function defaultAccount(accounts: Account[], key: string, exclude?: string | null): string | null {
    const remembered = readStorage(key);
    if (remembered && remembered !== exclude && accounts.some(a => String(a.id) === remembered)) return remembered;
    const candidates = accounts.filter(a => !a.archived && String(a.id) !== exclude);
    const fallback = candidates.find(a => a.type === 'CHECKING') ?? candidates[0];
    return fallback ? String(fallback.id) : null;
}

interface Props {
    /** The transaction to edit; absent for a new one. */
    transaction?: Transaction;
    usage: Record<number, number>;
    onDone: () => void;
}

/**
 * The quick-add form, also used to edit a transaction. A new expense needs only an amount: account and date are
 * preselected and the category is optional.
 */
export function TransactionForm({ transaction, usage, onDone }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { accounts, categories, tags: allTags, changed } = useData();
    const toFormError = useFormError();
    const navigate = useNavigate();
    const amountRef = useRef<HTMLInputElement>(null);

    const editing = transaction !== undefined;
    const [todayIso] = useState(today);
    const [kind, setKind] = useState<FormKind>((transaction?.kind as FormKind | undefined) ?? 'EXPENSE');
    const [amount, setAmount] = useState(() => (transaction ? fmt.moneyInput(transaction.amount) : ''));
    const [categoryId, setCategoryId] = useState<number | null>(transaction?.categoryId ?? null);
    const [accountChoice, setAccountChoice] = useState<string | null>(() => {
        const id = transaction?.fromAccountId ?? transaction?.toAccountId;
        return id == null ? null : String(id);
    });
    const [transferToChoice, setTransferToChoice] = useState<string | null>(() =>
        transaction?.kind === 'TRANSFER' && transaction.toAccountId != null ? String(transaction.toAccountId) : null,
    );
    const [date, setDate] = useState(() => transaction?.date ?? today());
    // A generated adjustment note ("Balance set to …") is not shown, so saving the form drops it.
    const [note, setNote] = useState(transaction ? (visibleNote(transaction) ?? '') : '');
    const [tags, setTags] = useState<string[]>(transaction?.tags ?? []);
    const [addAnother, setAddAnother] = useState(() => readStorage(ADD_ANOTHER_KEY) === 'true');
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    // What the form showed when it opened, to tell unsaved changes apart ("rendi ricorrente" needs the saved movement).
    const values = JSON.stringify([kind, amount, categoryId, accountChoice, transferToChoice, date, note, tags]);
    const [openedWith] = useState(values);
    const dirty = values !== openedWith;

    // Open accounts, plus the edited transaction's own accounts even if archived since.
    const keep = new Set([transaction?.fromAccountId, transaction?.toAccountId].filter(id => id != null));
    const usable = (accounts ?? []).filter(a => !a.archived || keep.has(a.id));
    const accountId = accountChoice ?? defaultAccount(usable, LAST_ACCOUNT_KEY);
    const transferTo = transferToChoice ?? defaultAccount(usable, LAST_TRANSFER_TO_KEY, accountId);
    const account = usable.find(a => String(a.id) === accountId);
    const accountOptions = usable.map(a => ({
        value: String(a.id),
        label: a.currency === 'EUR' ? a.name : `${a.name} (${a.currency})`,
    }));
    const adjustmentRaises = transaction?.kind === 'ADJUSTMENT' && transaction.toAccountId != null;
    const showCategory = kind === 'EXPENSE' || kind === 'INCOME';

    const kindOptions = (['EXPENSE', 'INCOME', 'TRANSFER'] as const).map(value => ({
        value,
        label: t(`kinds.${value}`),
    }));

    const validate = (): TransactionRequest | null => {
        const errors: Record<string, string> = {};
        const { value, error } = parseDecimal(amount, fmt.locale, MONEY_DECIMALS);
        if (error === 'tooManyDecimals') errors.amount = t('errors.tooManyDecimals', { count: MONEY_DECIMALS });
        else if (value == null || value <= 0) errors.amount = t('quickAdd.invalidAmount');
        if (!accountId) errors.fromAccountId = t('quickAdd.chooseAccount');
        if (kind === 'TRANSFER') {
            if (!transferTo) errors.toAccountId = t('quickAdd.chooseAccount');
            else if (transferTo === accountId) errors.toAccountId = t('quickAdd.sameAccount');
        }
        setFieldErrors(errors);
        if (Object.keys(errors).length > 0 || value == null || !accountId) return null;

        const id = Number(accountId);
        const from = kind === 'EXPENSE' || kind === 'TRANSFER' || (kind === 'ADJUSTMENT' && !adjustmentRaises) ? id : null;
        const to =
            kind === 'INCOME' || (kind === 'ADJUSTMENT' && adjustmentRaises) ? id : kind === 'TRANSFER' ? Number(transferTo) : null;
        // Keep an imported "not counted" expense as it was; the API defaults counted to true otherwise.
        const counted = transaction && transaction.kind === kind && showCategory ? transaction.counted : null;
        return {
            date,
            kind,
            amount: value,
            fromAccountId: from,
            toAccountId: to,
            categoryId: showCategory ? categoryId : kind === 'ADJUSTMENT' ? (transaction?.categoryId ?? null) : null,
            note: note.trim() === '' ? null : note.trim(),
            counted,
            tags,
        };
    };

    const undo = async (created: Transaction, notificationId: string) => {
        notifications.hide(notificationId);
        try {
            await transactionsApi.delete(created.id);
            changed();
            notifications.show({ message: t('quickAdd.undone'), color: 'gray' });
        } catch {
            notifications.show({ message: t('quickAdd.undoFailed'), color: 'red' });
        }
    };

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        setFormError(null);
        const body = validate();
        if (!body) return;
        setBusy(true);
        try {
            if (editing) {
                await transactionsApi.update(transaction.id, body);
                changed();
                notifications.show({ message: t('quickAdd.updated'), color: 'teal', icon: <IconCheck size={18} /> });
                onDone();
                return;
            }
            const created = await transactionsApi.create(body);
            writeStorage(LAST_ACCOUNT_KEY, String(accountId));
            if (kind === 'TRANSFER' && transferTo) writeStorage(LAST_TRANSFER_TO_KEY, transferTo);
            changed();
            const notificationId = `transaction-${created.id}`;
            notifications.show({
                id: notificationId,
                color: 'teal',
                icon: <IconCheck size={18} />,
                autoClose: 7000,
                title: t('quickAdd.saved'),
                message: (
                    <Group justify="space-between" gap="xs" wrap="nowrap">
                        <Text size="sm">
                            {t(`kinds.${created.kind}`)} · {fmt.money(created.amount, created.currency)}
                        </Text>
                        <Button size="compact-sm" variant="light" onClick={() => void undo(created, notificationId)}>
                            {t('common.undo')}
                        </Button>
                    </Group>
                ),
            });
            if (addAnother) {
                setAmount('');
                setNote('');
                setTags([]);
                setCategoryId(null);
                amountRef.current?.focus();
            } else {
                onDone();
            }
        } catch (err) {
            const result = toFormError(err);
            if (result) {
                setFieldErrors(result.fieldErrors);
                setFormError(Object.keys(result.fieldErrors).length > 0 ? t('errors.checkFields') : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    const confirmDelete = () => {
        if (!transaction) return;
        modals.openConfirmModal({
            title: t('quickAdd.deleteTitle'),
            children: <Text size="sm">{t('quickAdd.deleteConfirm', { amount: fmt.money(transaction.amount, transaction.currency), date: fmt.date(transaction.date) })}</Text>,
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await transactionsApi.delete(transaction.id);
                    changed();
                    notifications.show({ message: t('quickAdd.deleted'), color: 'gray' });
                    onDone();
                } catch (err) {
                    const result = toFormError(err);
                    if (result) setFormError(result.message);
                }
            },
        });
    };

    /** "Rendi ricorrente": the recurring page opens its form pre-filled from the saved transaction. */
    const makeRecurring = () => {
        if (!transaction) return;
        const category = transaction.categoryId == null ? undefined : indexCategories(categories).get(transaction.categoryId)?.category;
        const state: MakeRecurringState = {
            fromTransaction: transaction,
            name: visibleNote(transaction) ?? category?.name ?? t(`kinds.${transaction.kind}`),
        };
        onDone();
        navigate(PATHS.recurring, { state });
    };

    const fieldError = (...keys: string[]) => keys.map(k => fieldErrors[k]).find(Boolean);
    const tagError = Object.entries(fieldErrors).find(([k]) => k.startsWith('tags'))?.[1];

    if (accounts && usable.length === 0) {
        return (
            <Alert color="yellow" title={t('quickAdd.noAccounts')}>
                {t('quickAdd.noAccountsDetail')}
            </Alert>
        );
    }

    return (
        <form onSubmit={submit} noValidate>
            <Stack gap="md">
                {kind === 'ADJUSTMENT' ? (
                    <Group gap="xs">
                        <Badge variant="light" color="gray">
                            {t('kinds.ADJUSTMENT')}
                        </Badge>
                        <Text size="sm" c="dimmed">
                            {t('quickAdd.adjustmentHint')}
                        </Text>
                    </Group>
                ) : (
                    <SegmentedControl
                        fullWidth
                        value={kind}
                        onChange={value => setKind(value as FormKind)}
                        data={kindOptions}
                        aria-label={t('quickAdd.kind')}
                        color={kind === 'EXPENSE' ? 'red' : kind === 'INCOME' ? 'teal' : 'blue'}
                    />
                )}

                <TextInput
                    ref={amountRef}
                    data-autofocus
                    label={t('quickAdd.amount')}
                    placeholder={fmt.locale === 'it-IT' ? '0,00' : '0.00'}
                    inputMode="decimal"
                    autoComplete="off"
                    enterKeyHint="done"
                    size="xl"
                    value={amount}
                    onChange={e => setAmount(e.currentTarget.value)}
                    error={fieldError('amount')}
                    rightSection={<Text c="dimmed" fw={600}>{account?.currency ?? 'EUR'}</Text>}
                    rightSectionWidth={64}
                    styles={{ input: { fontWeight: 700, fontSize: 'var(--mantine-font-size-xl)' } }}
                />

                {showCategory && categories && categories.length > 0 && (
                    <CategoryPicker
                        categories={categories}
                        usage={usage}
                        value={categoryId}
                        onChange={setCategoryId}
                        error={fieldError('categoryId')}
                    />
                )}

                {kind === 'TRANSFER' ? (
                    <Group grow align="flex-start">
                        <Select
                            label={t('quickAdd.from')}
                            data={accountOptions}
                            value={accountId}
                            onChange={setAccountChoice}
                            allowDeselect={false}
                            error={fieldError('fromAccountId')}
                        />
                        <Select
                            label={t('quickAdd.to')}
                            data={accountOptions}
                            value={transferTo}
                            onChange={setTransferToChoice}
                            allowDeselect={false}
                            error={fieldError('toAccountId')}
                        />
                    </Group>
                ) : (
                    <Select
                        label={t('quickAdd.account')}
                        data={accountOptions}
                        value={accountId}
                        onChange={setAccountChoice}
                        allowDeselect={false}
                        error={fieldError('fromAccountId', 'toAccountId')}
                    />
                )}

                <Stack gap={6}>
                    <DatePickerInput
                        label={t('quickAdd.date')}
                        value={date}
                        onChange={value => value && setDate(value)}
                        valueFormat="DD/MM/YYYY"
                        leftSection={<IconCalendar size={16} />}
                        error={fieldError('date')}
                    />
                    <Chip.Group value={date === todayIso ? 'today' : date === addDays(todayIso, -1) ? 'yesterday' : ''} onChange={value => setDate(value === 'yesterday' ? addDays(todayIso, -1) : todayIso)}>
                        <Group gap={6}>
                            <Chip value="today" size="xs">
                                {t('quickAdd.today')}
                            </Chip>
                            <Chip value="yesterday" size="xs">
                                {t('quickAdd.yesterday')}
                            </Chip>
                        </Group>
                    </Chip.Group>
                </Stack>

                <TextInput
                    label={t('quickAdd.note')}
                    placeholder={t('quickAdd.notePlaceholder')}
                    value={note}
                    maxLength={255}
                    onChange={e => setNote(e.currentTarget.value)}
                    error={fieldError('note')}
                />

                <TagsInput
                    label={t('quickAdd.tags')}
                    placeholder={tags.length === 0 ? t('quickAdd.tagsPlaceholder') : undefined}
                    data={(allTags ?? []).map(tag => tag.name)}
                    value={tags}
                    onChange={setTags}
                    maxTags={20}
                    splitChars={[',']}
                    clearable
                    error={tagError}
                    comboboxProps={{ withinPortal: true }}
                />

                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}

                {editing && isRecurringKind(transaction.kind) && (
                    <MakeRecurringButton
                        // Templates are always counted, and they are made from the saved movement.
                        blockedBy={!transaction.counted ? t('recurring.notCounted') : dirty ? t('recurring.saveFirst') : null}
                        disabled={busy}
                        onClick={makeRecurring}
                    />
                )}

                <Box
                    pos="sticky"
                    bottom={0}
                    py="sm"
                    style={{ background: 'var(--mantine-color-body)', zIndex: 1 }}
                >
                    <Group justify="space-between" gap="sm">
                        {editing ? (
                            <Button variant="subtle" color="red" leftSection={<IconTrash size={16} />} onClick={confirmDelete} disabled={busy}>
                                {t('common.delete')}
                            </Button>
                        ) : (
                            <Checkbox
                                label={t('quickAdd.addAnother')}
                                checked={addAnother}
                                onChange={e => {
                                    const checked = e.currentTarget.checked;
                                    setAddAnother(checked);
                                    writeStorage(ADD_ANOTHER_KEY, String(checked));
                                }}
                            />
                        )}
                        <Button type="submit" loading={busy} size="md" miw={120}>
                            {t('common.save')}
                        </Button>
                    </Group>
                </Box>
            </Stack>
        </form>
    );
}

/**
 * "Rendi ricorrente". When it can't be used (`blockedBy` says why) it stays visible and focusable with the reason in
 * a tooltip: a disabled button would show no tooltip and be skipped by the keyboard.
 */
function MakeRecurringButton({ blockedBy, disabled, onClick }: { blockedBy: string | null; disabled: boolean; onClick: () => void }) {
    const { t } = useTranslation();
    const button = (
        <Button
            variant="subtle"
            leftSection={<IconRepeat size={16} />}
            onClick={blockedBy ? undefined : onClick}
            disabled={disabled}
            data-disabled={blockedBy ? true : undefined}
            aria-disabled={blockedBy ? true : undefined}
            aria-description={blockedBy ?? undefined}
            style={{ alignSelf: 'flex-start' }}
        >
            {t('recurring.makeRecurring')}
        </Button>
    );
    return blockedBy ? (
        <Tooltip label={blockedBy} multiline maw={280} events={{ hover: true, focus: true, touch: true }}>
            {button}
        </Tooltip>
    ) : (
        button
    );
}
