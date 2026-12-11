import { useEffect, useMemo, useState, type FormEvent } from 'react';
import {
    Alert,
    Button,
    Group,
    NumberInput,
    SegmentedControl,
    Select,
    SimpleGrid,
    Stack,
    Switch,
    TagsInput,
    Text,
    TextInput,
} from '@mantine/core';
import { DatePickerInput } from '@mantine/dates';
import { notifications } from '@mantine/notifications';
import { IconAlertTriangle, IconCalendar, IconRepeat } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { categoriesApi } from '../../api/categories';
import { errorCode } from '../../api/client';
import { recurringApi } from '../../api/recurring';
import { useData } from '../../context/data';
import { useFormError } from '../../hooks/useApiError';
import type { ErrorCode } from '../../types/errors';
import type { CategoryUsage } from '../../types/ledger';
import {
    DAYS_OF_WEEK,
    RECURRING_KINDS,
    SCHEDULE_TYPES,
    type DayOfWeek,
    type RecurringKind,
    type RecurringTemplate,
    type RecurringTemplateRequest,
    type ScheduleType,
} from '../../types/planning';
import { indexCategories } from '../../utils/categories';
import { MONEY_DECIMALS, parseDecimal, today, useFormat } from '../../utils/format';
import {
    cleanSchedule,
    defaultStartOn,
    describeSchedule,
    isValidYearlyDay,
    maxDayOfMonth,
    OCCURRENCE_COUNT_CAP,
    pastDatesToPropose,
    requestOf,
    scheduleOn,
} from '../../utils/planning';
import { CategoryPicker } from '../quickadd/CategoryPicker';

/** Same window as the quick-add's "most used" ranking. */
const USAGE_DAYS = 90;

interface Props {
    /** The template to edit; absent for a new one. */
    template?: RecurringTemplate;
    /** Initial values of a new template ("rendi ricorrente"). */
    draft?: RecurringTemplateRequest;
    /** The date of the transaction the draft comes from, for the hint. */
    draftFrom?: string;
    onSaved: (template: RecurringTemplate) => void;
    onCancel: () => void;
}

/** The form field each API error code is about. */
const CODE_FIELDS: Partial<Record<ErrorCode, string>> = {
    SCHEDULE_INVALID_DAY: 'dayOfMonth',
    SCHEDULE_INCOMPLETE: 'schedule',
    RECURRING_END_BEFORE_START: 'endOn',
    RECURRING_TO_ACCOUNT: 'toAccountId',
};

const toNumber =(value: string | number) => (typeof value === 'number' ? value : value.trim() === '' ? null : Number(value));

/** Create or edit a recurring template: what (kind, amount, accounts, category, tags, note) and when (schedule). */
export function RecurringForm({ template, draft, draftFrom, onSaved, onCancel }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { accounts, categories, tags: allTags } = useData();
    const toFormError = useFormError();

    const [initial] = useState<RecurringTemplateRequest | null>(() => (template ? requestOf(template) : (draft ?? null)));
    const [todayIso] = useState(today);
    const [name, setName] = useState(initial?.name ?? '');
    const [kind, setKind] = useState<RecurringKind>(initial?.kind ?? 'EXPENSE');
    const [amount, setAmount] = useState(() => (initial ? fmt.moneyInput(initial.amount) : ''));
    const [accountChoice, setAccountChoice] = useState<string | null>(initial ? String(initial.accountId) : null);
    const [toChoice, setToChoice] = useState<string | null>(initial?.toAccountId != null ? String(initial.toAccountId) : null);
    const [categoryId, setCategoryId] = useState<number | null>(initial?.categoryId ?? null);
    const [note, setNote] = useState(initial?.note ?? '');
    const [tags, setTags] = useState<string[]>(initial?.tags ?? []);
    // Fields the initial schedule doesn't use default to the transaction's date in a draft, else to today.
    const referenceIso = draftFrom ?? todayIso;
    const [scheduleType, setScheduleType] = useState<ScheduleType>(initial?.schedule ?? 'MONTHLY');
    const [dayOfMonth, setDayOfMonth] = useState<number | null>(() => initial?.dayOfMonth ?? Number(referenceIso.slice(8, 10)));
    const [dayOfWeek, setDayOfWeek] = useState<DayOfWeek | null>(
        () => initial?.dayOfWeek ?? scheduleOn('WEEKLY', referenceIso).dayOfWeek,
    );
    const [month, setMonth] = useState<number | null>(() => initial?.month ?? Number(referenceIso.slice(5, 7)));
    const [intervalMonths, setIntervalMonths] = useState<number | null>(initial?.intervalMonths ?? 3);
    const [startOn, setStartOn] = useState<string | null>(initial?.startOn ?? todayIso);
    // In a draft the start follows the schedule (its first date after today) until the user picks one.
    const [startTouched, setStartTouched] = useState(false);
    const [endOn, setEndOn] = useState<string | null>(initial?.endOn ?? null);
    const [autoPost, setAutoPost] = useState(initial?.autoPost ?? false);
    const [active, setActive] = useState(initial?.active ?? true);
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const [usageRows, setUsageRows] = useState<CategoryUsage[]>([]);

    useEffect(() => {
        let cancelled = false;
        categoriesApi.usage(USAGE_DAYS).then(
            rows => {
                if (!cancelled) setUsageRows(rows);
            },
            () => {
                // Not essential: the categories just stay in alphabetical order.
            },
        );
        return () => {
            cancelled = true;
        };
    }, []);

    // A subcategory's uses also rank its parent in the top-level grid, as in the quick-add.
    const usage = useMemo(() => {
        const index = indexCategories(categories);
        const counts: Record<number, number> = {};
        for (const { categoryId: id, count } of usageRows) {
            counts[id] = (counts[id] ?? 0) + count;
            const parent = index.get(id)?.parent;
            if (parent) counts[parent.id] = (counts[parent.id] ?? 0) + count;
        }
        return counts;
    }, [usageRows, categories]);

    // Open accounts, plus the template's own even if archived since.
    const keep = new Set([initial?.accountId, initial?.toAccountId].filter(id => id != null));
    const usable = (accounts ?? []).filter(a => !a.archived || keep.has(a.id));
    const firstAccount = usable.find(a => a.type === 'CHECKING') ?? usable[0];
    const accountId = accountChoice ?? (firstAccount ? String(firstAccount.id) : null);
    const account = usable.find(a => String(a.id) === accountId);
    const accountOptions = usable.map(a => ({
        value: String(a.id),
        label: a.currency === 'EUR' ? a.name : `${a.name} (${a.currency})`,
    }));
    const showCategory = kind !== 'TRANSFER';

    const schedule = cleanSchedule({ schedule: scheduleType, dayOfMonth, dayOfWeek, month, intervalMonths });
    const preview = describeSchedule(schedule, t, fmt);
    const start = draftFrom && !template && !startTouched ? (defaultStartOn(schedule, draftFrom, todayIso) ?? startOn) : startOn;
    // Only for a new template: an existing one doesn't propose again the dates already confirmed or skipped.
    const pastDates = !template && start ? pastDatesToPropose(schedule, start, endOn, todayIso) : 0;
    const yearlyDayError =
        scheduleType === 'YEARLY' && month != null && dayOfMonth != null && dayOfMonth >= 1 && !isValidYearlyDay(month, dayOfMonth)
            ? t('recurring.form.invalidYearlyDay', { month: fmt.monthName(month), max: maxDayOfMonth(month) })
            : null;

    const validate = (): RecurringTemplateRequest | null => {
        const errors: Record<string, string> = {};
        if (name.trim() === '') errors.name = t('recurring.form.nameRequired');
        const parsed = parseDecimal(amount, fmt.locale, MONEY_DECIMALS);
        if (parsed.error === 'tooManyDecimals') errors.amount = t('errors.tooManyDecimals', { count: MONEY_DECIMALS });
        else if (parsed.value == null || parsed.value <= 0) errors.amount = t('quickAdd.invalidAmount');
        if (!accountId) errors.accountId = t('quickAdd.chooseAccount');
        if (kind === 'TRANSFER') {
            if (!toChoice) errors.toAccountId = t('quickAdd.chooseAccount');
            else if (toChoice === accountId) errors.toAccountId = t('quickAdd.sameAccount');
        }
        if (scheduleType !== 'WEEKLY' && (dayOfMonth == null || dayOfMonth < 1 || dayOfMonth > 31)) {
            errors.dayOfMonth = t('recurring.form.invalidDay');
        } else if (yearlyDayError) {
            errors.dayOfMonth = yearlyDayError;
        }
        if (scheduleType === 'WEEKLY' && dayOfWeek == null) errors.dayOfWeek = t('recurring.form.chooseWeekday');
        if (scheduleType === 'YEARLY' && month == null) errors.month = t('recurring.form.chooseMonth');
        if (scheduleType === 'EVERY_N_MONTHS' && (intervalMonths == null || intervalMonths < 1 || intervalMonths > 120)) {
            errors.intervalMonths = t('recurring.form.invalidInterval');
        }
        if (!start) errors.startOn = t('recurring.form.chooseStart');
        else if (endOn && endOn < start) errors.endOn = t('recurring.form.endBeforeStart');
        setFieldErrors(errors);
        if (Object.keys(errors).length > 0 || parsed.value == null || !accountId || !start) return null;
        return {
            name: name.trim(),
            kind,
            amount: parsed.value,
            accountId: Number(accountId),
            toAccountId: kind === 'TRANSFER' ? Number(toChoice) : null,
            categoryId: showCategory ? categoryId : null,
            note: note.trim() === '' ? null : note.trim(),
            tags,
            ...schedule,
            startOn: start,
            endOn,
            autoPost,
            active,
        };
    };

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        setFormError(null);
        const body = validate();
        if (!body) return;
        setBusy(true);
        try {
            const saved = template ? await recurringApi.update(template.id, body) : await recurringApi.create(body);
            notifications.show({ message: t('recurring.saved'), color: 'teal' });
            onSaved(saved);
        } catch (err) {
            const result = toFormError(err);
            if (result) {
                // A code about one field shows its message there.
                const code = errorCode(err);
                const field = code ? CODE_FIELDS[code] : undefined;
                const errors = field ? { ...result.fieldErrors, [field]: result.message } : result.fieldErrors;
                setFieldErrors(errors);
                setFormError(Object.keys(errors).length > 0 ? t('errors.checkFields') : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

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
                {draftFrom && (
                    <Alert variant="light" color="blue" icon={<IconRepeat size={18} />}>
                        {t('recurring.fromTransaction', { date: fmt.date(draftFrom) })}
                    </Alert>
                )}
                <TextInput
                    data-autofocus
                    label={t('recurring.form.name')}
                    placeholder={t('recurring.form.namePlaceholder')}
                    required
                    maxLength={100}
                    value={name}
                    onChange={e => setName(e.currentTarget.value)}
                    error={fieldErrors.name}
                />
                <SegmentedControl
                    fullWidth
                    value={kind}
                    onChange={value => setKind(value as RecurringKind)}
                    data={RECURRING_KINDS.map(value => ({ value, label: t(`kinds.${value}`) }))}
                    aria-label={t('quickAdd.kind')}
                    color={kind === 'EXPENSE' ? 'red' : kind === 'INCOME' ? 'teal' : 'blue'}
                />
                <TextInput
                    label={t('quickAdd.amount')}
                    description={t('recurring.form.amountHint')}
                    placeholder={fmt.locale === 'it-IT' ? '0,00' : '0.00'}
                    inputMode="decimal"
                    autoComplete="off"
                    value={amount}
                    onChange={e => setAmount(e.currentTarget.value)}
                    error={fieldErrors.amount}
                    rightSection={<Text c="dimmed" size="sm" fw={600}>{account?.currency ?? 'EUR'}</Text>}
                    rightSectionWidth={52}
                />
                {kind === 'TRANSFER' ? (
                    <SimpleGrid cols={{ base: 1, xs: 2 }} spacing="sm">
                        <Select
                            label={t('quickAdd.from')}
                            data={accountOptions}
                            value={accountId}
                            onChange={setAccountChoice}
                            allowDeselect={false}
                            error={fieldErrors.accountId}
                        />
                        <Select
                            label={t('quickAdd.to')}
                            data={accountOptions}
                            value={toChoice}
                            onChange={setToChoice}
                            allowDeselect={false}
                            error={fieldErrors.toAccountId}
                        />
                    </SimpleGrid>
                ) : (
                    <Select
                        label={t('quickAdd.account')}
                        data={accountOptions}
                        value={accountId}
                        onChange={setAccountChoice}
                        allowDeselect={false}
                        error={fieldErrors.accountId}
                    />
                )}
                {showCategory && categories && categories.length > 0 && (
                    <CategoryPicker
                        categories={categories}
                        usage={usage}
                        value={categoryId}
                        onChange={setCategoryId}
                        error={fieldErrors.categoryId}
                    />
                )}

                <Stack gap="xs">
                    <SimpleGrid cols={{ base: 1, xs: 2 }} spacing="sm">
                        <Select
                            label={t('recurring.form.scheduleType')}
                            data={SCHEDULE_TYPES.map(value => ({ value, label: t(`recurring.scheduleTypes.${value}`) }))}
                            value={scheduleType}
                            onChange={value => value && setScheduleType(value as ScheduleType)}
                            allowDeselect={false}
                            error={fieldErrors.schedule}
                        />
                        {scheduleType === 'WEEKLY' && (
                            <Select
                                label={t('recurring.form.dayOfWeek')}
                                data={DAYS_OF_WEEK.map((value, index) => ({ value, label: fmt.weekday(index + 1) }))}
                                value={dayOfWeek}
                                onChange={value => setDayOfWeek(value as DayOfWeek | null)}
                                allowDeselect={false}
                                error={fieldErrors.dayOfWeek}
                            />
                        )}
                        {scheduleType === 'YEARLY' && (
                            <Select
                                label={t('recurring.form.month')}
                                data={Array.from({ length: 12 }, (_, i) => ({ value: String(i + 1), label: fmt.monthName(i + 1) }))}
                                value={month == null ? null : String(month)}
                                onChange={value => setMonth(value == null ? null : Number(value))}
                                allowDeselect={false}
                                error={fieldErrors.month}
                            />
                        )}
                        {scheduleType === 'EVERY_N_MONTHS' && (
                            <NumberInput
                                label={t('recurring.form.intervalMonths')}
                                min={1}
                                max={120}
                                allowDecimal={false}
                                allowNegative={false}
                                value={intervalMonths ?? ''}
                                onChange={value => setIntervalMonths(toNumber(value))}
                                error={fieldErrors.intervalMonths}
                            />
                        )}
                        {scheduleType !== 'WEEKLY' && (
                            <NumberInput
                                label={t('recurring.form.dayOfMonth')}
                                min={1}
                                max={31}
                                allowDecimal={false}
                                allowNegative={false}
                                value={dayOfMonth ?? ''}
                                onChange={value => setDayOfMonth(toNumber(value))}
                                error={fieldErrors.dayOfMonth ?? yearlyDayError}
                            />
                        )}
                    </SimpleGrid>
                    {preview && (
                        <Text size="sm" c="dimmed" aria-live="polite">
                            {t('recurring.form.preview', { schedule: preview })}
                        </Text>
                    )}
                </Stack>

                <SimpleGrid cols={{ base: 1, xs: 2 }} spacing="sm">
                    <DatePickerInput
                        label={t('recurring.form.startOn')}
                        value={start}
                        onChange={value => {
                            setStartOn(value);
                            setStartTouched(true);
                        }}
                        valueFormat="DD/MM/YYYY"
                        leftSection={<IconCalendar size={16} />}
                        error={fieldErrors.startOn}
                    />
                    <DatePickerInput
                        label={t('recurring.form.endOn')}
                        value={endOn}
                        onChange={setEndOn}
                        valueFormat="DD/MM/YYYY"
                        leftSection={<IconCalendar size={16} />}
                        clearable
                        minDate={start ?? undefined}
                        error={fieldErrors.endOn}
                    />
                </SimpleGrid>
                {pastDates > 0 && (
                    <Alert color="yellow" variant="light" icon={<IconAlertTriangle size={18} />} aria-live="polite">
                        {t(autoPost ? 'recurring.form.pastDatesAuto' : 'recurring.form.pastDates', {
                            count: pastDates,
                            more: pastDates >= OCCURRENCE_COUNT_CAP ? '+' : '',
                        })}
                    </Alert>
                )}

                <TextInput
                    label={t('quickAdd.note')}
                    placeholder={t('quickAdd.notePlaceholder')}
                    value={note}
                    maxLength={255}
                    onChange={e => setNote(e.currentTarget.value)}
                    error={fieldErrors.note}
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

                <Switch
                    label={t('recurring.form.autoPost')}
                    description={t('recurring.form.autoPostHint')}
                    checked={autoPost}
                    onChange={e => setAutoPost(e.currentTarget.checked)}
                />
                {template && (
                    <Switch
                        label={t('recurring.form.active')}
                        description={t('recurring.form.activeHint')}
                        checked={active}
                        onChange={e => setActive(e.currentTarget.checked)}
                    />
                )}

                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}
                <Group justify="flex-end" gap="sm">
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
