import { useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { errorCode } from '../api/client';
import { recurringApi } from '../api/recurring';
import type { Draft } from '../app/compose';
import { useAccounts, useCategories, useCategoryUsage, useChanged, useTags } from '../data/queries';
import { useFormError } from '../data/useApiError';
import type { ErrorCode } from '../types/errors';
import {
    DAYS_OF_WEEK,
    RECURRING_KINDS,
    SCHEDULE_TYPES,
    type DayOfWeek,
    type RecurringKind,
    type RecurringTemplateRequest,
    type ScheduleType,
} from '../types/planning';
import { MONEY_DECIMALS, today, useFormat } from '../utils/format';
import {
    OCCURRENCE_COUNT_CAP,
    cleanSchedule,
    defaultStartOn,
    describeSchedule,
    isValidYearlyDay,
    maxDayOfMonth,
    pastDatesToPropose,
    requestOf,
    scheduleOn,
} from '../utils/planning';
import { Button } from '../ui/Button';
import { SelectField, SwitchField, TagsField, TextField } from '../ui/Field';
import { Segmented } from '../ui/Segmented';
import { Note } from '../ui/States';
import { toast } from '../ui/toast';
import { AmountField } from './AmountField';
import { CategoryPicker } from './CategoryPicker';
import { accountOptions, positive, usableAccounts } from './formTools';

/** The form field each API error code is about. */
const CODE_FIELDS: Partial<Record<ErrorCode, string>> = {
    SCHEDULE_INVALID_DAY: 'dayOfMonth',
    SCHEDULE_INCOMPLETE: 'schedule',
    RECURRING_END_BEFORE_START: 'endOn',
    RECURRING_TO_ACCOUNT: 'toAccountId',
};

const wholeNumber = (text: string) => (/^\d+$/.test(text.trim()) ? Number(text) : null);

/** Something that repeats: what (kind, amount, accounts, category) and when. */
export function RecurringForm({ draft, onDone }: { draft: Extract<Draft, { type: 'recurring' }>; onDone: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const changed = useChanged();
    const toFormError = useFormError();
    const { data: accounts } = useAccounts();
    const { data: categories } = useCategories();
    const { data: allTags } = useTags();
    const usage = useCategoryUsage();
    const { edit: template, draftFrom } = draft;

    const [initial] = useState<RecurringTemplateRequest | null>(() => (template ? requestOf(template) : (draft.draft ?? null)));
    const [todayIso] = useState(today);
    const reference = draftFrom ?? todayIso;
    const [name, setName] = useState(initial?.name ?? '');
    const [kind, setKind] = useState<RecurringKind>(initial?.kind ?? 'EXPENSE');
    const [amount, setAmount] = useState(() => fmt.moneyInput(initial?.amount));
    const [accountChoice, setAccountChoice] = useState<string | null>(initial ? String(initial.accountId) : null);
    const [toChoice, setToChoice] = useState<string | null>(initial?.toAccountId != null ? String(initial.toAccountId) : null);
    const [categoryId, setCategoryId] = useState<number | null>(initial?.categoryId ?? null);
    const [note, setNote] = useState(initial?.note ?? '');
    const [tags, setTags] = useState<string[]>(initial?.tags ?? []);
    const [type, setType] = useState<ScheduleType>(initial?.schedule ?? 'MONTHLY');
    const [day, setDay] = useState(() => String(initial?.dayOfMonth ?? Number(reference.slice(8, 10))));
    const [weekday, setWeekday] = useState<DayOfWeek | null>(() => initial?.dayOfWeek ?? scheduleOn('WEEKLY', reference).dayOfWeek);
    const [month, setMonth] = useState(() => initial?.month ?? Number(reference.slice(5, 7)));
    const [interval, setInterval] = useState(String(initial?.intervalMonths ?? 3));
    const [startOn, setStartOn] = useState(initial?.startOn ?? todayIso);
    // In a draft the start follows the schedule (its first date after today) until the user picks one.
    const [startTouched, setStartTouched] = useState(false);
    const [endOn, setEndOn] = useState(initial?.endOn ?? '');
    const [autoPost, setAutoPost] = useState(initial?.autoPost ?? false);
    const [active, setActive] = useState(initial?.active ?? true);
    const [errors, setErrors] = useState<Record<string, string>>({});
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const usable = usableAccounts(accounts, [initial?.accountId, initial?.toAccountId]);
    const first = usable.find(a => a.type === 'CHECKING') ?? usable[0];
    const accountId = accountChoice ?? (first ? String(first.id) : null);
    const options = accountOptions(usable);
    const categorized = kind !== 'TRANSFER';

    const dayOfMonth = wholeNumber(day);
    const intervalMonths = wholeNumber(interval);
    const schedule = cleanSchedule({ schedule: type, dayOfMonth, dayOfWeek: weekday, month, intervalMonths });
    const preview = describeSchedule(schedule, t, fmt);
    const start = draftFrom && !template && !startTouched ? (defaultStartOn(schedule, draftFrom, todayIso) ?? startOn) : startOn;
    // Only for a new one: an existing one doesn't propose again the dates already confirmed or skipped.
    const pastDates = !template && start ? pastDatesToPropose(schedule, start, endOn || null, todayIso) : 0;

    const validate = (): RecurringTemplateRequest | null => {
        const found: Record<string, string> = {};
        if (!name.trim()) found.name = t('recurring.form.nameRequired');
        const { value, tooPrecise } = positive(amount, fmt.locale, MONEY_DECIMALS);
        if (tooPrecise) found.amount = t('errors.tooManyDecimals', { count: MONEY_DECIMALS });
        else if (value == null) found.amount = t('quickAdd.invalidAmount');
        if (!accountId) found.accountId = t('quickAdd.chooseAccount');
        if (kind === 'TRANSFER') {
            if (!toChoice) found.toAccountId = t('quickAdd.chooseAccount');
            else if (toChoice === accountId) found.toAccountId = t('quickAdd.sameAccount');
        }
        if (type === 'WEEKLY') {
            if (weekday == null) found.dayOfWeek = t('recurring.form.chooseWeekday');
        } else if (dayOfMonth == null || dayOfMonth < 1 || dayOfMonth > 31) found.dayOfMonth = t('recurring.form.invalidDay');
        else if (type === 'YEARLY' && !isValidYearlyDay(month, dayOfMonth)) {
            found.dayOfMonth = t('recurring.form.invalidYearlyDay', { month: fmt.monthName(month), max: maxDayOfMonth(month) });
        }
        if (type === 'EVERY_N_MONTHS' && (intervalMonths == null || intervalMonths < 1 || intervalMonths > 120)) {
            found.intervalMonths = t('recurring.form.invalidInterval');
        }
        if (!start) found.startOn = t('recurring.form.chooseStart');
        else if (endOn && endOn < start) found.endOn = t('recurring.form.endBeforeStart');
        setErrors(found);
        if (Object.keys(found).length > 0 || value == null || !accountId) return null;
        return {
            name: name.trim(),
            kind,
            amount: value,
            accountId: Number(accountId),
            toAccountId: kind === 'TRANSFER' ? Number(toChoice) : null,
            categoryId: categorized ? categoryId : null,
            note: note.trim() || null,
            tags,
            ...schedule,
            startOn: start,
            endOn: endOn || null,
            autoPost,
            active,
        };
    };

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        setError(null);
        const body = validate();
        if (!body) return;
        setBusy(true);
        try {
            if (template) await recurringApi.update(template.id, body);
            else await recurringApi.create(body);
            void changed();
            toast({ message: t('recurring.saved') });
            onDone();
        } catch (err) {
            const result = toFormError(err);
            if (result) {
                const code = errorCode(err);
                const field = code ? CODE_FIELDS[code] : undefined;
                const found = field ? { ...result.fieldErrors, [field]: result.message } : result.fieldErrors;
                setErrors(found);
                setError(Object.keys(found).length > 0 ? t('errors.checkFields') : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate className="grid gap-6">
            {draftFrom && <Note>{t('recurring.fromTransaction', { date: fmt.date(draftFrom) })}</Note>}
            <Segmented full label={t('quickAdd.kind')} value={kind} onChange={setKind} options={RECURRING_KINDS.map(value => ({ value, label: t(`kinds.${value}`) }))} />
            <TextField autoFocus label={t('recurring.form.name')} placeholder={t('recurring.form.namePlaceholder')} maxLength={100} value={name} onChange={setName} error={errors.name} />
            <AmountField label={t('quickAdd.amount')} value={amount} onChange={setAmount} error={errors.amount} hint={t('recurring.form.amountHint')} currency={usable.find(a => String(a.id) === accountId)?.currency} />
            <div className="grid grid-cols-2 gap-x-3 gap-y-5">
                <SelectField
                    className={type === 'MONTHLY' || type === 'WEEKLY' ? undefined : 'col-span-2'}
                    label={t('recurring.form.scheduleType')}
                    options={SCHEDULE_TYPES.map(value => ({ value, label: t(`recurring.scheduleTypes.${value}`) }))}
                    value={type}
                    onChange={value => setType(value as ScheduleType)}
                    error={errors.schedule}
                />
                {type === 'WEEKLY' && (
                    <SelectField label={t('recurring.form.dayOfWeek')} options={DAYS_OF_WEEK.map((value, i) => ({ value, label: fmt.weekday(i + 1) }))} value={weekday} onChange={value => setWeekday(value as DayOfWeek)} error={errors.dayOfWeek} />
                )}
                {type === 'YEARLY' && (
                    <SelectField label={t('recurring.form.month')} options={Array.from({ length: 12 }, (_, i) => ({ value: String(i + 1), label: fmt.monthName(i + 1) }))} value={String(month)} onChange={value => setMonth(Number(value))} error={errors.month} />
                )}
                {type === 'EVERY_N_MONTHS' && <TextField label={t('recurring.form.intervalMonths')} inputMode="numeric" value={interval} onChange={setInterval} error={errors.intervalMonths} />}
                {type !== 'WEEKLY' && <TextField label={t('recurring.form.dayOfMonth')} inputMode="numeric" value={day} onChange={setDay} error={errors.dayOfMonth} />}
                <TextField
                    label={t('recurring.form.startOn')}
                    type="date"
                    value={start}
                    onChange={value => {
                        setStartOn(value);
                        setStartTouched(true);
                    }}
                    error={errors.startOn}
                />
                <TextField label={t('recurring.form.endOn')} type="date" min={start} value={endOn} onChange={setEndOn} error={errors.endOn} />
            </div>
            {preview && (
                <p className="-mt-2 text-sm text-ink-2" aria-live="polite">
                    {t('recurring.form.preview', { schedule: preview })}
                </p>
            )}
            {pastDates > 0 && (
                <Note kind="warn">
                    {t(autoPost ? 'recurring.form.pastDatesAuto' : 'recurring.form.pastDates', { count: pastDates, more: pastDates >= OCCURRENCE_COUNT_CAP ? '+' : '' })}
                </Note>
            )}
            <div className="grid gap-x-3 gap-y-5 sm:grid-cols-2">
                <SelectField className={kind === 'TRANSFER' ? undefined : 'sm:col-span-2'} label={t(kind === 'TRANSFER' ? 'quickAdd.from' : 'quickAdd.account')} options={options} value={accountId} onChange={setAccountChoice} error={errors.accountId} />
                {kind === 'TRANSFER' && <SelectField label={t('quickAdd.to')} options={options} value={toChoice} onChange={setToChoice} error={errors.toAccountId} />}
            </div>
            {categorized && categories && categories.length > 0 && (
                <CategoryPicker categories={categories} usage={usage} value={categoryId} onChange={setCategoryId} error={errors.categoryId} />
            )}
            <TextField label={t('quickAdd.note')} maxLength={255} value={note} onChange={setNote} error={errors.note} />
            <TagsField label={t('quickAdd.tags')} placeholder={t('quickAdd.tagsPlaceholder')} suggestions={allTags?.map(tag => tag.name)} value={tags} onChange={setTags} error={Object.entries(errors).find(([key]) => key.startsWith('tags'))?.[1]} />
            <SwitchField label={t('recurring.form.autoPost')} hint={t('recurring.form.autoPostHint')} checked={autoPost} onChange={setAutoPost} />
            <SwitchField label={t('recurring.form.active')} hint={t('recurring.form.activeHint')} checked={active} onChange={setActive} />
            {error && <Note kind="error">{error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={busy}>
                {t('common.save')}
            </Button>
        </form>
    );
}
