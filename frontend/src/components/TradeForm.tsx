import { useState, type FormEvent } from 'react';
import { Alert, Button, Group, SegmentedControl, Select, SimpleGrid, Stack, Text, TextInput } from '@mantine/core';
import { DatePickerInput } from '@mantine/dates';
import { IconCalendar } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { tradesApi } from '../api/trades';
import { useFormError } from '../hooks/useApiError';
import type { Account } from '../types/ledger';
import type { Instrument, Trade, TradeRequest, TradeSide } from '../types/investments';
import { parseDecimal, today, useFormat } from '../utils/format';

interface Props {
    instruments: Instrument[];
    accounts: Account[];
    /** The trade being edited; absent for a new one. */
    trade?: Trade;
    onSaved: (trade: Trade) => void;
    onCancel: () => void;
}

/** Cash accounts a trade can use: EUR and not archived (plus the edited trade's own account). */
function tradeAccounts(accounts: Account[], keepId?: number): Account[] {
    return accounts.filter(a => a.id === keepId || (a.currency === 'EUR' && !a.archived));
}

function defaultAccountId(accounts: Account[]): string | null {
    if (accounts.length === 1) return String(accounts[0].id);
    const broker = accounts.find(a => a.type === 'BROKER');
    return broker ? String(broker.id) : null;
}

/**
 * Buy/sell form. A trade is entered as quantity and gross amount (as the broker shows them); the unit price is derived.
 */
export function TradeForm({ instruments, accounts, trade, onSaved, onCancel }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const eligible = tradeAccounts(accounts, trade?.accountId);
    const [maxDate] = useState(today);
    const [side, setSide] = useState<TradeSide>(trade?.side ?? 'BUY');
    const [instrumentId, setInstrumentId] = useState<string | null>(trade ? String(trade.instrumentId) : null);
    const [accountId, setAccountId] = useState<string | null>(trade ? String(trade.accountId) : defaultAccountId(eligible));
    const [date, setDate] = useState(() => trade?.date ?? today());
    const [quantity, setQuantity] = useState(() => fmt.toInput(trade?.quantity));
    const [amount, setAmount] = useState(() => fmt.toInput(trade?.amount));
    const [fees, setFees] = useState(() => (trade && trade.fees !== 0 ? fmt.toInput(trade.fees) : ''));
    const [taxes, setTaxes] = useState(() => (trade && trade.taxes !== 0 ? fmt.toInput(trade.taxes) : ''));
    const [note, setNote] = useState(trade?.note ?? '');
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const toFormError = useFormError();

    const q = parseDecimal(quantity);
    const a = parseDecimal(amount);
    const f = parseDecimal(fees) ?? 0;
    const tx = side === 'SELL' ? (parseDecimal(taxes) ?? 0) : 0;
    const unitPrice = q != null && q > 0 && a != null ? a / q : null;
    const cash = a == null ? null : side === 'BUY' ? -(a + f) : a - f - tx;

    const instrumentOptions = [...instruments]
        .sort((x, y) => x.name.localeCompare(y.name, fmt.locale))
        .map(i => ({ value: String(i.id), label: `${i.name} (${i.isin})` }));

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        setError(null);
        const errors: Record<string, string> = {};
        if (!instrumentId) errors.instrumentId = t('trades.form.required');
        if (!accountId) errors.accountId = t('trades.form.required');
        if (q == null || q <= 0) errors.quantity = t('trades.form.invalidQuantity');
        if (a == null || a <= 0) errors.amount = t('trades.form.invalidAmount');
        if (fees.trim() !== '' && parseDecimal(fees) == null) errors.fees = t('trades.form.invalidNumber');
        if (side === 'SELL' && taxes.trim() !== '' && parseDecimal(taxes) == null) errors.taxes = t('trades.form.invalidNumber');
        setFieldErrors(errors);
        if (Object.keys(errors).length > 0 || q == null || a == null) return;

        const body: TradeRequest = {
            date,
            side,
            instrumentId: Number(instrumentId),
            accountId: Number(accountId),
            quantity: q,
            amount: a,
            fees: f,
            taxes: tx,
            note: note.trim() === '' ? null : note.trim(),
        };
        setBusy(true);
        try {
            onSaved(trade ? await tradesApi.update(trade.id, body) : await tradesApi.create(body));
        } catch (err) {
            const result = toFormError(err);
            if (result) {
                setFieldErrors(result.fieldErrors);
                setError(Object.keys(result.fieldErrors).length > 0 ? t('errors.checkFields') : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit}>
            <Stack gap="sm">
                <SegmentedControl
                    fullWidth
                    value={side}
                    onChange={value => setSide(value as TradeSide)}
                    data={[
                        { value: 'BUY', label: t('kinds.BUY') },
                        { value: 'SELL', label: t('kinds.SELL') },
                    ]}
                    aria-label={t('trades.form.side')}
                />
                <Select
                    label={t('trades.form.instrument')}
                    data={instrumentOptions}
                    value={instrumentId}
                    onChange={setInstrumentId}
                    searchable
                    required
                    error={fieldErrors.instrumentId}
                />
                <SimpleGrid cols={{ base: 1, xs: 2 }} spacing="sm">
                    <Select
                        label={t('trades.form.account')}
                        data={eligible.map(acc => ({ value: String(acc.id), label: acc.name }))}
                        value={accountId}
                        onChange={setAccountId}
                        required
                        error={fieldErrors.accountId}
                    />
                    <DatePickerInput
                        label={t('trades.form.date')}
                        value={date}
                        maxDate={maxDate}
                        onChange={value => value && setDate(value)}
                        valueFormat="DD/MM/YYYY"
                        leftSection={<IconCalendar size={16} />}
                        required
                        error={fieldErrors.date}
                    />
                    <TextInput
                        label={t('trades.form.quantity')}
                        inputMode="decimal"
                        value={quantity}
                        onChange={e => setQuantity(e.currentTarget.value)}
                        required
                        error={fieldErrors.quantity}
                    />
                    <TextInput
                        label={t('trades.form.amount')}
                        inputMode="decimal"
                        value={amount}
                        onChange={e => setAmount(e.currentTarget.value)}
                        required
                        error={fieldErrors.amount}
                    />
                    <TextInput
                        label={t('trades.form.fees')}
                        inputMode="decimal"
                        placeholder="0"
                        value={fees}
                        onChange={e => setFees(e.currentTarget.value)}
                        error={fieldErrors.fees}
                    />
                    {side === 'SELL' && (
                        <TextInput
                            label={t('trades.form.taxes')}
                            inputMode="decimal"
                            placeholder="0"
                            value={taxes}
                            onChange={e => setTaxes(e.currentTarget.value)}
                            error={fieldErrors.taxes}
                        />
                    )}
                </SimpleGrid>
                <TextInput
                    label={t('trades.form.note')}
                    maxLength={255}
                    value={note}
                    onChange={e => setNote(e.currentTarget.value)}
                    error={fieldErrors.note}
                />
                <Text size="sm" c="dimmed">
                    {t('trades.form.summary', { price: fmt.price(unitPrice, 'EUR'), cash: fmt.signedMoney(cash) })}
                </Text>
                {error && (
                    <Alert color="red" variant="light">
                        {error}
                    </Alert>
                )}
                <Group justify="flex-end">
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
