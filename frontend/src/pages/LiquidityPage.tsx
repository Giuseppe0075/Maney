import { useEffect, useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
    ActionIcon,
    Alert,
    Box,
    Button,
    Card,
    Group,
    Menu,
    Modal,
    Select,
    Stack,
    Switch,
    Text,
    TextInput,
    Tooltip,
} from '@mantine/core';
import { DatePickerInput } from '@mantine/dates';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import {
    IconArchive,
    IconArchiveOff,
    IconCalendar,
    IconCheck,
    IconDotsVertical,
    IconList,
    IconPencil,
    IconPlusMinus,
    IconPlus,
    IconScale,
    IconSelector,
    IconTrash,
    IconWallet,
} from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { accountsApi } from '../api/accounts';
import { errorCode } from '../api/client';
import { PATHS } from '../components/layout/nav';
import { NUMERIC_CELL } from '../components/charts/style';
import { CountUp } from '../components/CountUp';
import { CashFlowSection } from '../components/reports/CashFlowSection';
import { SectionTabs } from '../components/layout/SectionTabs';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useFormError } from '../hooks/useApiError';
import { ACCOUNT_TYPES, type Account, type AccountRequest, type AccountType } from '../types/ledger';
import { MONEY_DECIMALS, parseDecimal, today, useFormat } from '../utils/format';
import { formatIban, isValidIban, normalizeIban } from '../utils/iban';

/** Sum of balances per currency. */
function totalsByCurrency(accounts: Account[]): [string, number][] {
    const totals = new Map<string, number>();
    for (const a of accounts) totals.set(a.currency, (totals.get(a.currency) ?? 0) + a.balance);
    return [...totals.entries()].map(([currency, total]) => [currency, Math.round(total * 100) / 100]);
}

/** Liquidity: the accounts with their balances, then income and expenses over time. */
export function LiquidityPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { accounts, error, refresh, changed } = useData();
    const [editing, setEditing] = useState<Account | 'new' | null>(null);
    const [balanceOf, setBalanceOf] = useState<Account | null>(null);
    // "Imposta saldo" linked from elsewhere (the bank import's reconciliation): ?balance=<account id>&value=…&date=….
    const [params, setParams] = useSearchParams();
    const linkedAccount = (accounts ?? []).find(a => String(a.id) === params.get('balance')) ?? null;
    const balanceTarget = balanceOf ?? linkedAccount;
    const linkedValue = linkedAccount && !balanceOf ? params.get('value') : null;
    const linkedDate = linkedAccount && !balanceOf ? params.get('date') : null;
    const closeBalance = () => {
        setBalanceOf(null);
        if (params.has('balance'))
            setParams(
                previous => {
                    const next = new URLSearchParams(previous);
                    ['balance', 'value', 'date'].forEach(key => next.delete(key));
                    return next;
                },
                { replace: true },
            );
    };
    // The account the page shows, in the URL (?account=<id>) so that a reload or a link keeps it; none means all.
    const selected = (accounts ?? []).find(a => String(a.id) === params.get('account')) ?? null;
    const select = (account: Account | null) =>
        setParams(
            previous => {
                const next = new URLSearchParams(previous);
                if (account) next.set('account', String(account.id));
                else next.delete('account');
                return next;
            },
            { replace: true },
        );
    const toFormError = useFormError();

    // Balances change with every transaction: reload them whenever the page is opened.
    useEffect(() => refresh(), [refresh]);

    const open = (accounts ?? []).filter(a => !a.archived);
    const archived = (accounts ?? []).filter(a => a.archived);

    const toggleArchive = async (account: Account) => {
        try {
            await accountsApi.update(account.id, { ...requestOf(account), archived: !account.archived });
            changed();
            notifications.show({
                message: account.archived ? t('accounts.restored', { name: account.name }) : t('accounts.archivedDone', { name: account.name }),
                color: 'teal',
            });
        } catch (err) {
            const result = toFormError(err);
            if (result) notifications.show({ message: result.message, color: 'red' });
        }
    };

    const confirmDelete = (account: Account) =>
        modals.openConfirmModal({
            title: t('accounts.deleteTitle'),
            children: <Text size="sm">{t('accounts.deleteConfirm', { name: account.name })}</Text>,
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await accountsApi.delete(account.id);
                    changed();
                    notifications.show({ message: t('accounts.deleted', { name: account.name }), color: 'gray' });
                } catch (err) {
                    if (errorCode(err) === 'ACCOUNT_IN_USE') {
                        notifications.show({ title: t('accounts.deleteTitle'), message: t('errors.codes.ACCOUNT_IN_USE'), color: 'red', autoClose: 8000 });
                        return;
                    }
                    const result = toFormError(err);
                    if (result) notifications.show({ message: result.message, color: 'red' });
                }
            },
        });

    const actions = { edit: setEditing, setBalance: setBalanceOf, toggleArchive, remove: confirmDelete };
    const totals = selected ? [[selected.currency, selected.balance] as [string, number]] : totalsByCurrency(open);

    return (
        <>
            <PageHeader title={t('liquidity.title')} />
            <SectionTabs section="liquidity" />

            {error && <ErrorAlert message={error} onRetry={refresh} />}
            {!accounts && !error && <LoadingState />}
            {accounts && accounts.length === 0 && (
                <Empty title={t('accounts.empty')} description={t('accounts.emptyHint')} icon={<IconWallet size={32} stroke={1.5} />}>
                    <Button leftSection={<IconPlus size={16} />} onClick={() => setEditing('new')}>
                        {t('accounts.add')}
                    </Button>
                    <Button variant="default" component={Link} to={PATHS.import}>
                        {t('nav.import')}
                    </Button>
                </Empty>
            )}

            {accounts && accounts.length > 0 && (
                <>
                    <Card withBorder>
                        <Group gap="xs" wrap="nowrap" justify="space-between">
                            <AccountPicker
                                open={open}
                                archived={archived}
                                selected={selected}
                                onSelect={select}
                                onCreate={() => setEditing('new')}
                            />
                            {selected && <AccountMenu account={selected} {...actions} />}
                        </Group>
                        {totals.map(([currency, total]) => (
                            <Text key={currency} fz={36} fw={700} lh={1.2} mt="xs" c={total < 0 ? 'red' : undefined} style={NUMERIC_CELL}>
                                <CountUp value={total} format={value => fmt.money(value, currency)} />
                            </Text>
                        ))}
                        <Text size="sm" c="dimmed" mt={4}>
                            {selected
                                ? [
                                      // The type names are plural group headings: only when nothing else says what it is.
                                      selected.institution || t(`accountTypes.${selected.type}`),
                                      selected.iban ? formatIban(selected.iban) : null,
                                      selected.archived ? t('accounts.archivedBadge') : null,
                                  ]
                                      .filter(Boolean)
                                      .join(' · ')
                                : t('liquidity.openAccounts', { count: open.length })}
                        </Text>
                    </Card>
                    <Box mt="xl">
                        <CashFlowSection accountId={selected?.id ?? null} />
                    </Box>
                </>
            )}

            <Modal
                opened={editing !== null}
                onClose={() => setEditing(null)}
                title={editing === 'new' ? t('accounts.add') : t('accounts.edit')}
            >
                {editing !== null && (
                    <AccountForm
                        key={editing === 'new' ? 'new' : editing.id}
                        account={editing === 'new' ? undefined : editing}
                        onDone={() => setEditing(null)}
                    />
                )}
            </Modal>
            <Modal opened={balanceTarget !== null} onClose={closeBalance} title={t('accounts.balance.title')}>
                {balanceTarget && (
                    <BalanceForm
                        key={balanceTarget.id}
                        account={balanceTarget}
                        initialValue={linkedValue}
                        initialDate={linkedDate}
                        onDone={closeBalance}
                    />
                )}
            </Modal>
        </>
    );
}

const requestOf = (account: Account): AccountRequest => ({
    name: account.name,
    type: account.type,
    currency: account.currency,
    institution: account.institution,
    iban: account.iban,
    note: account.note,
    archived: account.archived,
});

interface CardActions {
    edit: (account: Account) => void;
    setBalance: (account: Account) => void;
    toggleArchive: (account: Account) => void;
    remove: (account: Account) => void;
}

/** One button that shows the chosen account (or all of them) and opens the list, with "New account" at the end. */
function AccountPicker({
    open,
    archived,
    selected,
    onSelect,
    onCreate,
}: {
    open: Account[];
    archived: Account[];
    selected: Account | null;
    onSelect: (account: Account | null) => void;
    onCreate: () => void;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const mark = (on: boolean) => (on ? <IconCheck size={16} /> : <Box w={16} />);
    const item = (account: Account) => (
        <Menu.Item
            key={account.id}
            onClick={() => onSelect(account)}
            leftSection={mark(selected?.id === account.id)}
            rightSection={
                <Text size="sm" c={account.balance < 0 ? 'red' : 'dimmed'} style={NUMERIC_CELL}>
                    {fmt.money(account.balance, account.currency)}
                </Text>
            }
        >
            <Text size="sm" truncate maw={190}>
                {account.name}
            </Text>
        </Menu.Item>
    );
    return (
        <Menu position="bottom-start" withinPortal width={320} shadow="md">
            <Menu.Target>
                <Button
                    variant="default"
                    leftSection={<IconWallet size={18} />}
                    rightSection={<IconSelector size={16} />}
                    aria-label={t('liquidity.picker.label')}
                    miw={0}
                    styles={{ label: { overflow: 'hidden', textOverflow: 'ellipsis' } }}
                >
                    {selected ? selected.name : t('liquidity.picker.all')}
                </Button>
            </Menu.Target>
            <Menu.Dropdown mah={420} style={{ overflowY: 'auto' }}>
                <Menu.Item onClick={() => onSelect(null)} leftSection={mark(selected === null)} fw={600}>
                    {t('liquidity.picker.all')}
                </Menu.Item>
                {open.length > 0 && <Menu.Divider />}
                {open.map(item)}
                {archived.length > 0 && (
                    <>
                        <Menu.Divider />
                        <Menu.Label>{t('accounts.archived', { count: archived.length })}</Menu.Label>
                        {archived.map(item)}
                    </>
                )}
                <Menu.Divider />
                <Menu.Item leftSection={<IconPlus size={16} />} onClick={onCreate} c="teal">
                    {t('accounts.add')}
                </Menu.Item>
            </Menu.Dropdown>
        </Menu>
    );
}

/** What can be done with the chosen account. */
function AccountMenu({ account, edit, setBalance, toggleArchive, remove }: { account: Account } & CardActions) {
    const { t } = useTranslation();
    return (
        <Menu position="bottom-end" withinPortal>
            <Menu.Target>
                <ActionIcon variant="subtle" color="gray" size="lg" aria-label={t('accounts.actionsFor', { name: account.name })}>
                    <IconDotsVertical size={18} />
                </ActionIcon>
            </Menu.Target>
            <Menu.Dropdown>
                <Menu.Item leftSection={<IconList size={16} />} component={Link} to={`${PATHS.transactions}?accountId=${account.id}`}>
                    {t('accounts.transactions')}
                </Menu.Item>
                <Menu.Item leftSection={<IconScale size={16} />} onClick={() => setBalance(account)}>
                    {t('accounts.balance.title')}
                </Menu.Item>
                <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => edit(account)}>
                    {t('common.edit')}
                </Menu.Item>
                <Menu.Item
                    leftSection={account.archived ? <IconArchiveOff size={16} /> : <IconArchive size={16} />}
                    onClick={() => toggleArchive(account)}
                >
                    {account.archived ? t('accounts.restore') : t('accounts.archive')}
                </Menu.Item>
                <Menu.Divider />
                <Menu.Item color="red" leftSection={<IconTrash size={16} />} onClick={() => remove(account)}>
                    {t('common.delete')}
                </Menu.Item>
            </Menu.Dropdown>
        </Menu>
    );
}

function AccountForm({ account, onDone }: { account?: Account; onDone: () => void }) {
    const { t } = useTranslation();
    const { changed } = useData();
    const toFormError = useFormError();
    const [name, setName] = useState(account?.name ?? '');
    const [type, setType] = useState<AccountType>(account?.type ?? 'CHECKING');
    const [currency, setCurrency] = useState(account?.currency ?? 'EUR');
    const [institution, setInstitution] = useState(account?.institution ?? '');
    const [iban, setIban] = useState(account?.iban ? formatIban(account.iban) : '');
    const [note, setNote] = useState(account?.note ?? '');
    const [archived, setArchived] = useState(account?.archived ?? false);
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setFormError(null);
        const code = currency.trim().toUpperCase();
        if (!/^[A-Z]{3}$/.test(code)) {
            setFieldErrors({ currency: t('accounts.form.currencyInvalid') });
            return;
        }
        const normalizedIban = normalizeIban(iban);
        if (normalizedIban && !isValidIban(normalizedIban)) {
            setFieldErrors({ iban: t('accounts.form.ibanInvalid') });
            return;
        }
        const body: AccountRequest = {
            name: name.trim(),
            type,
            currency: code,
            institution: institution.trim() || null,
            iban: normalizedIban,
            note: note.trim() || null,
            archived,
        };
        setBusy(true);
        try {
            if (account) await accountsApi.update(account.id, body);
            else await accountsApi.create(body);
            changed();
            notifications.show({ message: t('accounts.saved', { name: body.name }), color: 'teal' });
            onDone();
        } catch (err) {
            switch (errorCode(err)) {
                case 'DUPLICATE_NAME':
                    setFieldErrors({ name: t('accounts.form.nameConflict') });
                    return;
                case 'ACCOUNT_CURRENCY_LOCKED':
                    setFieldErrors({ currency: t('errors.codes.ACCOUNT_CURRENCY_LOCKED') });
                    return;
                case 'IBAN_IN_USE':
                    setFieldErrors({ iban: t('errors.codes.IBAN_IN_USE') });
                    return;
            }
            const result = toFormError(err);
            if (result) {
                setFieldErrors(result.fieldErrors);
                setFormError(Object.keys(result.fieldErrors).length > 0 ? null : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit}>
            <Stack gap="sm">
                <TextInput
                    data-autofocus
                    label={t('accounts.form.name')}
                    required
                    maxLength={100}
                    value={name}
                    onChange={e => setName(e.currentTarget.value)}
                    error={fieldErrors.name}
                />
                <Select
                    label={t('accounts.form.type')}
                    data={ACCOUNT_TYPES.map(value => ({ value, label: t(`accountTypes.${value}`) }))}
                    value={type}
                    onChange={value => value && setType(value as AccountType)}
                    allowDeselect={false}
                    error={fieldErrors.type}
                />
                <TextInput
                    label={t('accounts.form.currency')}
                    description={t('accounts.form.currencyHint')}
                    required
                    maxLength={3}
                    value={currency}
                    onChange={e => setCurrency(e.currentTarget.value.toUpperCase())}
                    error={fieldErrors.currency}
                    autoCapitalize="characters"
                />
                <TextInput
                    label={t('accounts.form.institution')}
                    maxLength={100}
                    value={institution}
                    onChange={e => setInstitution(e.currentTarget.value)}
                    error={fieldErrors.institution}
                />
                <TextInput
                    label={t('accounts.form.iban')}
                    description={t('accounts.form.ibanHint')}
                    // Room for any spacing: the IBAN itself is checked after removing it.
                    maxLength={64}
                    value={iban}
                    onChange={e => setIban(e.currentTarget.value)}
                    error={fieldErrors.iban}
                    autoCapitalize="characters"
                    autoComplete="off"
                    spellCheck={false}
                />
                <TextInput
                    label={t('accounts.form.note')}
                    maxLength={255}
                    value={note}
                    onChange={e => setNote(e.currentTarget.value)}
                    error={fieldErrors.note}
                />
                {account && (
                    <Switch
                        label={t('accounts.form.archived')}
                        description={t('accounts.form.archivedHint')}
                        checked={archived}
                        onChange={e => setArchived(e.currentTarget.checked)}
                    />
                )}
                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}
                <Group justify="flex-end" mt="sm">
                    <Button variant="default" onClick={onDone} disabled={busy}>
                        {t('common.cancel')}
                    </Button>
                    <Button type="submit" loading={busy}>
                        {t('common.save')}
                    </Button>
                </Group>
            </Stack>
        </form>
    );
}

const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

function BalanceForm({
    account,
    initialValue,
    initialDate,
    onDone,
}: {
    account: Account;
    /** A balance to start from, as a plain number ("1234.5"). */
    initialValue?: string | null;
    /** An ISO date to start from. */
    initialDate?: string | null;
    onDone: () => void;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { changed } = useData();
    const toFormError = useFormError();
    const [value, setValue] = useState(() => {
        const number = initialValue == null ? NaN : Number(initialValue);
        return Number.isFinite(number) ? fmt.toInput(number) : '';
    });
    const [date, setDate] = useState(() => (initialDate && ISO_DATE.test(initialDate) ? initialDate : today()));
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const flipSign = () => setValue(v => (v.trim().startsWith('-') ? v.trim().slice(1) : `-${v.trim()}`));

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setFormError(null);
        const { value: balance, error } = parseDecimal(value, fmt.locale, MONEY_DECIMALS);
        if (error === 'tooManyDecimals') {
            return setFieldErrors({ balance: t('errors.tooManyDecimals', { count: MONEY_DECIMALS }) });
        }
        if (balance == null) return setFieldErrors({ balance: t('accounts.balance.invalid') });
        setFieldErrors({});
        setBusy(true);
        try {
            const updated = await accountsApi.setBalance(account.id, { balance, date });
            changed();
            notifications.show({
                message: t('accounts.balance.done', { name: account.name, amount: fmt.money(updated.balance, updated.currency) }),
                color: 'teal',
            });
            onDone();
        } catch (err) {
            const result = toFormError(err);
            if (result) {
                setFieldErrors(result.fieldErrors);
                setFormError(Object.keys(result.fieldErrors).length > 0 ? null : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit}>
            <Stack gap="sm">
                <Text size="sm">
                    {t('accounts.balance.current', { name: account.name, amount: fmt.money(account.balance, account.currency) })}
                </Text>
                <TextInput
                    data-autofocus
                    label={t('accounts.balance.value')}
                    inputMode="decimal"
                    autoComplete="off"
                    required
                    value={value}
                    onChange={e => setValue(e.currentTarget.value)}
                    error={fieldErrors.balance}
                    rightSection={<Text c="dimmed" size="sm">{account.currency}</Text>}
                    rightSectionWidth={52}
                    leftSection={
                        <Tooltip label={t('accounts.balance.flipSign')}>
                            <ActionIcon variant="subtle" color="gray" onClick={flipSign} aria-label={t('accounts.balance.flipSign')}>
                                <IconPlusMinus size={16} />
                            </ActionIcon>
                        </Tooltip>
                    }
                />
                <DatePickerInput
                    label={t('accounts.balance.date')}
                    value={date}
                    onChange={next => next && setDate(next)}
                    valueFormat="DD/MM/YYYY"
                    leftSection={<IconCalendar size={16} />}
                    error={fieldErrors.date}
                />
                <Alert variant="light" color="blue">
                    {t('accounts.balance.explain')}
                </Alert>
                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}
                <Group justify="flex-end">
                    <Button variant="default" onClick={onDone} disabled={busy}>
                        {t('common.cancel')}
                    </Button>
                    <Button type="submit" loading={busy}>
                        {t('accounts.balance.submit')}
                    </Button>
                </Group>
            </Stack>
        </form>
    );
}
