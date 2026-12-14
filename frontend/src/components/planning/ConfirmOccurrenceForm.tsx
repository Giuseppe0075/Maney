import { useState, type FormEvent } from 'react';
import { Alert, Badge, Button, Group, Select, Stack, Text, TextInput } from '@mantine/core';
import { DatePickerInput } from '@mantine/dates';
import { IconCalendar } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { errorCode } from '../../api/client';
import { recurringApi } from '../../api/recurring';
import { useData } from '../../context/data';
import { useFormError } from '../../hooks/useApiError';
import type { ConfirmRequest, DueOccurrence, OccurrenceResponse } from '../../types/planning';
import { indexCategories, withEmoji } from '../../utils/categories';
import { MONEY_DECIMALS, parseDecimal, useFormat } from '../../utils/format';
import { isStaleOccurrence } from '../../utils/planning';

interface Props {
    item: DueOccurrence;
    onConfirmed: (result: OccurrenceResponse) => void;
    /** The occurrence was handled, or paused, elsewhere meanwhile; gets the translated reason. */
    onStale: (message: string) => void;
    onCancel: () => void;
}

/**
 * "Edit before confirming" a due occurrence: the transaction form's fields the confirmation can override (amount,
 * date, account, note), pre-filled from the template. Kind, category, destination and tags come from the template.
 * Confirming through the occurrence (not as a plain new transaction) is what links it and advances the template.
 */
export function ConfirmOccurrenceForm({ item, onConfirmed, onStale, onCancel }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { accounts, categories } = useData();
    const toFormError = useFormError();
    const [amount, setAmount] = useState(() => fmt.moneyInput(item.amount));
    const [date, setDate] = useState<string | null>(item.dueOn);
    const [accountId, setAccountId] = useState<string | null>(String(item.accountId));
    const [note, setNote] = useState(item.note ?? '');
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const usable = (accounts ?? []).filter(a => !a.archived || a.id === item.accountId);
    const accountOptions = usable.map(a => ({ value: String(a.id), label: a.currency === 'EUR' ? a.name : `${a.name} (${a.currency})` }));
    const category = item.categoryId == null ? undefined : indexCategories(categories).get(item.categoryId)?.category;
    const destination = item.toAccountId == null ? null : (accounts ?? []).find(a => a.id === item.toAccountId)?.name;
    const currency = usable.find(a => String(a.id) === accountId)?.currency ?? item.currency;

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        setFormError(null);
        const errors: Record<string, string> = {};
        const parsed = parseDecimal(amount, fmt.locale, MONEY_DECIMALS);
        if (parsed.error === 'tooManyDecimals') errors.amount = t('errors.tooManyDecimals', { count: MONEY_DECIMALS });
        else if (parsed.value == null || parsed.value <= 0) errors.amount = t('quickAdd.invalidAmount');
        if (!accountId) errors.accountId = t('quickAdd.chooseAccount');
        else if (item.toAccountId != null && Number(accountId) === item.toAccountId) errors.accountId = t('quickAdd.sameAccount');
        setFieldErrors(errors);
        if (Object.keys(errors).length > 0) return;
        const body: ConfirmRequest = {
            amount: parsed.value,
            date,
            accountId: Number(accountId),
            // Null keeps the template's note.
            note: note.trim() === '' ? null : note.trim(),
        };
        setBusy(true);
        try {
            onConfirmed(await recurringApi.confirm(item.templateId, item.dueOn, body));
        } catch (err) {
            const result = toFormError(err);
            if (result && isStaleOccurrence(errorCode(err))) {
                onStale(result.message);
            } else if (result) {
                setFieldErrors(result.fieldErrors);
                setFormError(Object.keys(result.fieldErrors).length > 0 ? t('errors.checkFields') : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate>
            <Stack gap="md">
                <Group gap="xs">
                    <Badge variant="light" color={item.kind === 'EXPENSE' ? 'red' : item.kind === 'INCOME' ? 'teal' : 'blue'}>
                        {t(`kinds.${item.kind}`)}
                    </Badge>
                    {category && <Text size="sm">{withEmoji(category)}</Text>}
                    <Text size="sm" c="dimmed">
                        {t('planning.due.dueOn', { date: fmt.date(item.dueOn) })}
                    </Text>
                </Group>
                <TextInput
                    data-autofocus
                    label={t('quickAdd.amount')}
                    inputMode="decimal"
                    autoComplete="off"
                    size="lg"
                    value={amount}
                    onChange={e => setAmount(e.currentTarget.value)}
                    error={fieldErrors.amount}
                    rightSection={<Text c="dimmed" fw={600}>{currency}</Text>}
                    rightSectionWidth={56}
                    styles={{ input: { fontWeight: 700 } }}
                />
                <Select
                    label={item.kind === 'TRANSFER' ? t('quickAdd.from') : t('quickAdd.account')}
                    description={destination ? `${t('quickAdd.to')}: ${destination}` : undefined}
                    data={accountOptions}
                    value={accountId}
                    onChange={setAccountId}
                    allowDeselect={false}
                    error={fieldErrors.accountId}
                />
                <DatePickerInput
                    label={t('quickAdd.date')}
                    description={date !== item.dueOn ? t('planning.due.dateHint', { date: fmt.date(item.dueOn) }) : undefined}
                    value={date}
                    onChange={value => value && setDate(value)}
                    valueFormat="DD/MM/YYYY"
                    leftSection={<IconCalendar size={16} />}
                    error={fieldErrors.date}
                />
                <TextInput
                    label={t('quickAdd.note')}
                    value={note}
                    maxLength={255}
                    onChange={e => setNote(e.currentTarget.value)}
                    error={fieldErrors.note}
                />
                {item.problem && (
                    <Alert color="yellow" variant="light">
                        {t('planning.due.problem', { problem: item.problem })}
                    </Alert>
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
                        {t('planning.due.submit')}
                    </Button>
                </Group>
            </Stack>
        </form>
    );
}
