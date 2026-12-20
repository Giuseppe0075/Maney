import { useCallback, useState, type FormEvent } from 'react';
import {
    ActionIcon,
    Alert,
    Badge,
    Box,
    Button,
    Card,
    Divider,
    Group,
    Menu,
    Modal,
    Select,
    SimpleGrid,
    Stack,
    Switch,
    Text,
    TextInput,
    Title,
} from '@mantine/core';
import { MonthPickerInput } from '@mantine/dates';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import { IconChevronLeft, IconChevronRight, IconDotsVertical, IconPencil, IconPigMoney, IconPlus, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { budgetsApi } from '../api/budgets';
import { errorCode } from '../api/client';
import { BudgetMeter } from '../components/planning/BudgetMeter';
import { SectionTabs } from '../components/layout/SectionTabs';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useFormError } from '../hooks/useApiError';
import { useLoad } from '../hooks/useLoad';
import type { Budget, BudgetRequest } from '../types/planning';
import { withEmoji } from '../utils/categories';
import { MONEY_DECIMALS, addMonths, monthOf, parseDecimal, today, useFormat } from '../utils/format';
import { showsProjection } from '../utils/planning';

const TOTAL = 'total';

/** Month-picker values are dates (yyyy-mm-dd); budgets use months (yyyy-MM). */
const toPicker = (month: string | null) => (month ? `${month}-01` : null);
const fromPicker = (value: string | null) => (value ? value.slice(0, 7) : null);

/** Monthly budgets: progress for a chosen month, and the list of budgets to create, edit and delete. */
export function BudgetsPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { version } = useData();
    const toFormError = useFormError();
    const [current] = useState(() => monthOf(today()));
    const [month, setMonth] = useState(current);
    const [editing, setEditing] = useState<Budget | 'new' | null>(null);

    const progressLoader = useCallback(() => {
        void version; // spending changes with every transaction
        return budgetsApi.progress(month);
    }, [month, version]);
    const progress = useLoad(progressLoader);
    const budgets = useLoad(budgetsApi.list);
    const reloadAll = () => {
        progress.reload();
        budgets.reload();
    };

    const confirmDelete = (budget: Budget) => {
        const name = budget.categoryId == null ? t('budgets.total') : (budget.categoryName ?? '');
        modals.openConfirmModal({
            title: t('budgets.deleteTitle'),
            children: <Text size="sm">{t('budgets.deleteConfirm', { name })}</Text>,
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await budgetsApi.delete(budget.id);
                    notifications.show({ message: t('budgets.deleted'), color: 'gray' });
                    reloadAll();
                } catch (err) {
                    const result = toFormError(err);
                    if (result) notifications.show({ message: result.message, color: 'red' });
                }
            },
        });
    };

    const data = progress.data?.month === month ? progress.data : null;
    const total = data?.budgets.find(b => b.categoryId == null);
    const perCategory = data?.budgets.filter(b => b.categoryId != null) ?? [];
    const projection = data ? showsProjection(data.elapsedDays, data.daysInMonth) : false;

    return (
        <>
            <PageHeader title={t('liquidity.title')}>
                <Button leftSection={<IconPlus size={18} />} onClick={() => setEditing('new')}>
                    {t('budgets.add')}
                </Button>
            </PageHeader>
            <SectionTabs section="liquidity" />

            <Group justify="space-between" mb="md" gap="xs" wrap="wrap">
                <Group gap={4} wrap="nowrap">
                    <ActionIcon variant="default" size="lg" onClick={() => setMonth(m => addMonths(m, -1))} aria-label={t('budgets.prevMonth')}>
                        <IconChevronLeft size={18} />
                    </ActionIcon>
                    <Text fw={600} miw={110} ta="center" tt="capitalize" aria-live="polite">
                        {fmt.month(month)}
                    </Text>
                    <ActionIcon variant="default" size="lg" onClick={() => setMonth(m => addMonths(m, 1))} aria-label={t('budgets.nextMonth')}>
                        <IconChevronRight size={18} />
                    </ActionIcon>
                    {month !== current && (
                        <Button variant="subtle" size="compact-sm" onClick={() => setMonth(current)}>
                            {t('budgets.thisMonth')}
                        </Button>
                    )}
                </Group>
                {data && projection && (
                    <Text size="sm" c="dimmed">
                        {t('budgets.dayOf', { elapsed: data.elapsedDays, days: data.daysInMonth })}
                    </Text>
                )}
            </Group>

            {progress.error && <ErrorAlert message={progress.error} onRetry={progress.reload} />}
            {!data && !progress.error && <LoadingState />}
            {data && data.budgets.length === 0 && (
                <Empty title={t('budgets.empty')} description={t('budgets.emptyHint')} icon={<IconPigMoney size={32} stroke={1.5} />}>
                    <Button leftSection={<IconPlus size={16} />} onClick={() => setEditing('new')}>
                        {t('budgets.add')}
                    </Button>
                </Empty>
            )}
            {data && data.budgets.length > 0 && (
                <Stack gap="md" style={{ opacity: progress.loading ? 0.6 : 1, transition: 'opacity 150ms' }}>
                    {total && (
                        <Card withBorder>
                            <BudgetMeter item={total} currency={data.currency} showProjected={projection} />
                        </Card>
                    )}
                    {perCategory.length > 0 && (
                        <Card withBorder>
                            <Stack gap={0} component="ul" m={0} p={0} style={{ listStyle: 'none' }}>
                                {perCategory.map((item, index) => (
                                    <Box component="li" key={item.budgetId}>
                                        {index > 0 && <Divider my="sm" />}
                                        <BudgetMeter item={item} currency={data.currency} showProjected={projection} />
                                    </Box>
                                ))}
                            </Stack>
                        </Card>
                    )}
                    <Text size="xs" c="dimmed">
                        {t('budgets.legend')}
                    </Text>
                </Stack>
            )}

            <Title order={2} size="h4" mt="xl" mb="sm">
                {t('budgets.definitions')}
            </Title>
            {budgets.error && <ErrorAlert message={budgets.error} onRetry={budgets.reload} />}
            {!budgets.data && !budgets.error && <LoadingState />}
            {budgets.data && budgets.data.length === 0 && (
                <Text size="sm" c="dimmed">
                    {t('budgets.emptyHint')}
                </Text>
            )}
            {budgets.data && budgets.data.length > 0 && (
                <Card withBorder p={0}>
                    {budgets.data.map((budget, index) => {
                        const name = budget.categoryId == null ? t('budgets.total') : (budget.categoryName ?? '');
                        return (
                            <Box key={budget.id}>
                                {index > 0 && <Divider />}
                                <Group justify="space-between" wrap="nowrap" px="md" py="sm" gap="sm">
                                    <Box miw={0}>
                                        <Group gap={6} wrap="wrap">
                                            <Text fw={600} truncate>
                                                {budget.categoryEmoji ? `${budget.categoryEmoji} ${name}` : name}
                                            </Text>
                                            {budget.rollover && (
                                                <Badge size="xs" variant="light" color="gray">
                                                    {t('budgets.rollover')}
                                                </Badge>
                                            )}
                                        </Group>
                                        <Text size="sm" c="dimmed">
                                            {t('budgets.perMonth', { amount: fmt.money(budget.amount, budget.currency) })} ·{' '}
                                            {budget.toMonth
                                                ? t('budgets.fromTo', { from: fmt.month(budget.fromMonth), to: fmt.month(budget.toMonth) })
                                                : t('budgets.from', { from: fmt.month(budget.fromMonth) })}
                                        </Text>
                                    </Box>
                                    <Menu position="bottom-end" withinPortal>
                                        <Menu.Target>
                                            <ActionIcon variant="subtle" color="gray" aria-label={t('budgets.actionsFor', { name })}>
                                                <IconDotsVertical size={18} />
                                            </ActionIcon>
                                        </Menu.Target>
                                        <Menu.Dropdown>
                                            <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => setEditing(budget)}>
                                                {t('common.edit')}
                                            </Menu.Item>
                                            <Menu.Divider />
                                            <Menu.Item color="red" leftSection={<IconTrash size={16} />} onClick={() => confirmDelete(budget)}>
                                                {t('common.delete')}
                                            </Menu.Item>
                                        </Menu.Dropdown>
                                    </Menu>
                                </Group>
                            </Box>
                        );
                    })}
                </Card>
            )}

            <Modal opened={editing !== null} onClose={() => setEditing(null)} title={editing === 'new' ? t('budgets.add') : t('budgets.edit')}>
                {editing !== null && (
                    <BudgetForm
                        key={editing === 'new' ? 'new' : editing.id}
                        budget={editing === 'new' ? undefined : editing}
                        defaultMonth={month}
                        onCancel={() => setEditing(null)}
                        onSaved={() => {
                            setEditing(null);
                            reloadAll();
                        }}
                    />
                )}
            </Modal>
        </>
    );
}

function BudgetForm({
    budget,
    defaultMonth,
    onSaved,
    onCancel,
}: {
    budget?: Budget;
    defaultMonth: string;
    onSaved: () => void;
    onCancel: () => void;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { categories } = useData();
    const toFormError = useFormError();
    const [category, setCategory] = useState<string | null>(
        budget ? (budget.categoryId == null ? TOTAL : String(budget.categoryId)) : null,
    );
    const [amount, setAmount] = useState(() => (budget ? fmt.moneyInput(budget.amount) : ''));
    const [fromMonth, setFromMonth] = useState<string | null>(budget?.fromMonth ?? defaultMonth);
    const [toMonth, setToMonth] = useState<string | null>(budget?.toMonth ?? null);
    const [rollover, setRollover] = useState(budget?.rollover ?? false);
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    // A field's error goes as soon as the field changes; the next submit checks everything again.
    const clearErrors = (...fields: string[]) =>
        setFieldErrors(previous =>
            fields.some(field => field in previous)
                ? Object.fromEntries(Object.entries(previous).filter(([field]) => !fields.includes(field)))
                : previous,
        );

    // Budgets are set on top-level categories; their subcategories are included.
    const options = [
        { value: TOTAL, label: t('budgets.form.totalOption') },
        ...(categories ?? []).map(c => ({ value: String(c.id), label: withEmoji(c) })),
    ];

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        setFormError(null);
        const errors: Record<string, string> = {};
        const parsed = parseDecimal(amount, fmt.locale, MONEY_DECIMALS);
        if (category == null) errors.categoryId = t('budgets.form.chooseCategory');
        if (parsed.error === 'tooManyDecimals') errors.amount = t('errors.tooManyDecimals', { count: MONEY_DECIMALS });
        else if (parsed.value == null || parsed.value <= 0) errors.amount = t('quickAdd.invalidAmount');
        if (!fromMonth) errors.fromMonth = t('budgets.form.pickMonth');
        else if (toMonth && toMonth < fromMonth) errors.toMonth = t('budgets.form.toBeforeFrom');
        setFieldErrors(errors);
        if (Object.keys(errors).length > 0 || parsed.value == null || !fromMonth) return;
        const body: BudgetRequest = {
            categoryId: category === TOTAL ? null : Number(category),
            amount: parsed.value,
            fromMonth,
            toMonth,
            rollover,
        };
        setBusy(true);
        try {
            if (budget) await budgetsApi.update(budget.id, body);
            else await budgetsApi.create(body);
            notifications.show({ message: t('budgets.saved'), color: 'teal' });
            onSaved();
        } catch (err) {
            if (errorCode(err) === 'BUDGET_OVERLAP') {
                setFormError(t('budgets.form.overlap'));
                return;
            }
            const result = toFormError(err);
            if (result) {
                setFieldErrors(result.fieldErrors);
                setFormError(Object.keys(result.fieldErrors).length > 0 ? t('errors.checkFields') : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate>
            <Stack gap="sm">
                <Select
                    data-autofocus
                    label={t('budgets.form.category')}
                    description={t('budgets.form.categoryHint')}
                    data={options}
                    value={category}
                    onChange={value => {
                        setCategory(value);
                        clearErrors('categoryId');
                    }}
                    searchable
                    // Typing filters the list and Enter picks the first match; it never submits the form.
                    selectFirstOptionOnChange
                    onKeyDown={e => {
                        if (e.key === 'Enter') e.preventDefault();
                    }}
                    allowDeselect={false}
                    error={fieldErrors.categoryId}
                />
                <TextInput
                    label={t('budgets.form.amount')}
                    inputMode="decimal"
                    autoComplete="off"
                    placeholder={fmt.locale === 'it-IT' ? '0,00' : '0.00'}
                    value={amount}
                    onChange={e => {
                        setAmount(e.currentTarget.value);
                        clearErrors('amount');
                    }}
                    error={fieldErrors.amount}
                    rightSection={<Text c="dimmed" size="sm">EUR</Text>}
                    rightSectionWidth={52}
                />
                <SimpleGrid cols={{ base: 1, xs: 2 }} spacing="sm">
                    <MonthPickerInput
                        label={t('budgets.form.fromMonth')}
                        placeholder={t('budgets.form.pickMonth')}
                        valueFormat="MMM YYYY"
                        value={toPicker(fromMonth)}
                        onChange={value => {
                            setFromMonth(fromPicker(value));
                            // "To before from" is about both months.
                            clearErrors('fromMonth', 'toMonth');
                        }}
                        error={fieldErrors.fromMonth}
                    />
                    <MonthPickerInput
                        label={t('budgets.form.toMonth')}
                        placeholder={t('budgets.form.pickMonth')}
                        valueFormat="MMM YYYY"
                        value={toPicker(toMonth)}
                        onChange={value => {
                            setToMonth(fromPicker(value));
                            clearErrors('toMonth');
                        }}
                        clearable
                        minDate={toPicker(fromMonth) ?? undefined}
                        error={fieldErrors.toMonth}
                    />
                </SimpleGrid>
                {budget && (
                    <Text size="xs" c="dimmed">
                        {t('budgets.form.changeHint')}
                    </Text>
                )}
                <Switch
                    label={t('budgets.form.rollover')}
                    description={t('budgets.form.rolloverHint')}
                    checked={rollover}
                    onChange={e => {
                        setRollover(e.currentTarget.checked);
                        clearErrors('rollover');
                    }}
                />
                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}
                <Group justify="flex-end" mt="sm">
                    <Button variant="default" onClick={onCancel} disabled={busy}>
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
