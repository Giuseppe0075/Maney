import { useState, type FormEvent } from 'react';
import { IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { errorCode } from '../api/client';
import { tradesApi } from '../api/trades';
import type { Draft } from '../app/compose';
import { PATHS } from '../app/paths';
import { useAccounts, useChanged, useInstruments } from '../data/queries';
import { useFormError } from '../data/useApiError';
import type { ErrorCode } from '../types/errors';
import type { TradeRequest, TradeSide } from '../types/investments';
import type { Account } from '../types/ledger';
import { QUANTITY_DECIMALS, TRADE_AMOUNT_DECIMALS, parseDecimal, today, useFormat, type DecimalInput } from '../utils/format';
import { Button, TextLink } from '../ui/Button';
import { confirm } from '../ui/confirm';
import { ComboField, SelectField, TextField } from '../ui/Field';
import { Segmented } from '../ui/Segmented';
import { Note } from '../ui/States';
import { toast } from '../ui/toast';
import { AmountField } from './AmountField';

/** The form field each API error code is about. */
const CODE_FIELDS: Partial<Record<ErrorCode, string>> = {
    OVERSELL: 'quantity',
    FUTURE_TRADE: 'date',
    TRADE_CURRENCY: 'accountId',
    TAXES_ON_BUY: 'taxes',
    COSTS_EXCEED_AMOUNT: 'fees',
};

/** The account choice for a trade that moves no money. */
const NO_ACCOUNT = 'none';

function defaultAccountId(accounts: Account[]): string {
    if (accounts.length === 1) return String(accounts[0].id);
    const broker = accounts.find(a => a.type === 'BROKER');
    return broker ? String(broker.id) : NO_ACCOUNT;
}

/** A trade is entered as quantity and gross amount, as the broker shows them; the unit price is derived. */
export function TradeForm({ draft, onDone }: { draft: Extract<Draft, { type: 'trade' }>; onDone: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const changed = useChanged();
    const toFormError = useFormError();
    const { data: instruments } = useInstruments();
    const { data: accounts } = useAccounts();
    const trade = draft.edit;
    const [maxDate] = useState(today);
    const [side, setSide] = useState<TradeSide>(trade?.side ?? draft.side ?? 'BUY');
    const [instrumentId, setInstrumentId] = useState<string | null>(() => {
        const id = trade?.instrumentId ?? draft.instrumentId;
        return id == null ? null : String(id);
    });
    const [accountChoice, setAccountChoice] = useState<string | null>(trade ? (trade.accountId == null ? NO_ACCOUNT : String(trade.accountId)) : null);
    const [date, setDate] = useState(trade?.date ?? maxDate);
    const [quantity, setQuantity] = useState(() => fmt.toInput(trade?.quantity));
    const [amount, setAmount] = useState(() => fmt.toInput(trade?.amount));
    const [fees, setFees] = useState(() => (trade && trade.fees !== 0 ? fmt.toInput(trade.fees) : ''));
    const [taxes, setTaxes] = useState(() => (trade && trade.taxes !== 0 ? fmt.toInput(trade.taxes) : ''));
    const [note, setNote] = useState(trade?.note ?? '');
    const [errors, setErrors] = useState<Record<string, string>>({});
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const eligible = (accounts ?? []).filter(a => (a.currency === 'EUR' && !a.archived) || a.id === trade?.accountId);
    const accountId = accountChoice ?? defaultAccountId(eligible);
    const inputs = {
        quantity: parseDecimal(quantity, fmt.locale, QUANTITY_DECIMALS),
        amount: parseDecimal(amount, fmt.locale, TRADE_AMOUNT_DECIMALS),
        fees: parseDecimal(fees, fmt.locale, TRADE_AMOUNT_DECIMALS),
        taxes: parseDecimal(taxes, fmt.locale, TRADE_AMOUNT_DECIMALS),
    };
    const q = inputs.quantity.value;
    const a = inputs.amount.value;
    const f = inputs.fees.value ?? 0;
    const tx = side === 'SELL' ? (inputs.taxes.value ?? 0) : 0;
    const unitPrice = q != null && q > 0 && a != null ? a / q : null;
    const cash = a == null ? null : side === 'BUY' ? -(a + f) : a - f - tx;

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        // Without the accounts it would be saved as moving no money.
        if (busy || !accounts) return;
        if (busy) return;
        setError(null);
        const found: Record<string, string> = {};
        const problem = (input: DecimalInput, max: number, otherwise: string) =>
            input.error === 'tooManyDecimals' ? t('errors.tooManyDecimals', { count: max }) : otherwise;
        if (!instrumentId) found.instrumentId = t('trades.form.required');
        if (!date) found.date = t('trades.form.required');
        if (q == null || q <= 0) found.quantity = problem(inputs.quantity, QUANTITY_DECIMALS, t('trades.form.invalidQuantity'));
        if (a == null || a <= 0) found.amount = problem(inputs.amount, TRADE_AMOUNT_DECIMALS, t('trades.form.invalidAmount'));
        if (inputs.fees.error) found.fees = problem(inputs.fees, TRADE_AMOUNT_DECIMALS, t('trades.form.invalidNumber'));
        if (side === 'SELL' && inputs.taxes.error) found.taxes = problem(inputs.taxes, TRADE_AMOUNT_DECIMALS, t('trades.form.invalidNumber'));
        setErrors(found);
        if (Object.keys(found).length > 0 || q == null || a == null) return;
        const body: TradeRequest = {
            date,
            side,
            instrumentId: Number(instrumentId),
            accountId: accountId === NO_ACCOUNT ? null : Number(accountId),
            quantity: q,
            amount: a,
            fees: f,
            taxes: tx,
            note: note.trim() || null,
        };
        setBusy(true);
        try {
            if (trade) await tradesApi.update(trade.id, body);
            else await tradesApi.create(body);
            void changed();
            toast({ message: t(trade ? 'trades.updated' : 'trades.saved') });
            onDone();
        } catch (err) {
            const result = toFormError(err);
            const code = errorCode(err);
            const field = code ? CODE_FIELDS[code] : undefined;
            if (result && field) setErrors({ [field]: result.message });
            else if (result) {
                setErrors(result.fieldErrors);
                setError(Object.keys(result.fieldErrors).length > 0 ? t('errors.checkFields') : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    const remove = async () => {
        if (!trade) return;
        const sure = await confirm({
            title: t('trades.deleteTitle'),
            message: t('trades.deleteConfirm', {
                side: t(`kinds.${trade.side}`),
                instrument: instruments?.find(i => i.id === trade.instrumentId)?.name ?? '',
                date: fmt.date(trade.date),
            }),
            action: t('common.delete'),
            danger: true,
        });
        if (!sure) return;
        try {
            await tradesApi.delete(trade.id);
            void changed();
            toast({ kind: 'note', message: t('composer.tradeDeleted') });
            onDone();
        } catch (err) {
            const result = toFormError(err);
            if (result) setError(result.message);
        }
    };

    if (instruments && instruments.length === 0) {
        return (
            <Note kind="warn" title={t('instruments.empty')}>
                {t('instruments.emptyHint')}{' '}
                <TextLink to={PATHS.instruments} onClick={onDone}>
                    {t('instruments.add')}
                </TextLink>
            </Note>
        );
    }

    return (
        <form onSubmit={submit} noValidate className="grid gap-6">
            <Segmented
                full
                label={t('trades.form.side')}
                value={side}
                onChange={setSide}
                options={(['BUY', 'SELL'] as const).map(value => ({ value, label: t(`kinds.${value}`) }))}
            />
            <AmountField autoFocus label={t('trades.form.amount')} value={amount} onChange={setAmount} error={errors.amount} />
            <ComboField
                label={t('trades.form.instrument')}
                placeholder={t('composer.findInstrument')}
                options={[...(instruments ?? [])].sort((x, y) => x.name.localeCompare(y.name, fmt.locale)).map(i => ({ value: String(i.id), label: i.name }))}
                value={instrumentId}
                onChange={setInstrumentId}
                error={errors.instrumentId}
            />
            <div className="grid grid-cols-2 gap-x-3 gap-y-5">
                <TextField label={t('trades.form.quantity')} inputMode="decimal" autoComplete="off" value={quantity} onChange={setQuantity} error={errors.quantity} />
                <TextField label={t('trades.form.date')} type="date" max={maxDate} value={date} onChange={setDate} error={errors.date} />
                <TextField label={t('trades.form.fees')} inputMode="decimal" autoComplete="off" placeholder="0" value={fees} onChange={setFees} error={errors.fees} />
                {side === 'SELL' && <TextField label={t('trades.form.taxes')} inputMode="decimal" autoComplete="off" placeholder="0" value={taxes} onChange={setTaxes} error={errors.taxes} />}
                <SelectField
                    className={side === 'SELL' ? 'col-span-2' : undefined}
                    label={t('trades.form.account')}
                    options={[...eligible.map(x => ({ value: String(x.id), label: x.name })), { value: NO_ACCOUNT, label: t('trades.form.noAccount') }]}
                    value={accountId}
                    onChange={setAccountChoice}
                    hint={accountId === NO_ACCOUNT ? t('trades.form.noAccountHelp') : undefined}
                    error={errors.accountId}
                />
            </div>
            <TextField label={t('trades.form.note')} maxLength={255} value={note} onChange={setNote} error={errors.note} />
            {unitPrice != null && (
                <p className="num rounded-2xl bg-fill px-4 py-3 text-sm" aria-live="polite">
                    {t('trades.form.summary', { price: fmt.price(unitPrice, 'EUR'), cash: fmt.signedMoney(cash) })}
                </p>
            )}
            {error && <Note kind="error">{error}</Note>}
            <div className="flex gap-2">
                <Button type="submit" variant="solid" size="lg" busy={busy} disabled={!accounts} className="flex-1">
                    {t('common.save')}
                </Button>
                {trade && (
                    <Button size="lg" className="px-4 text-down" aria-label={t('common.delete')} title={t('common.delete')} onClick={() => void remove()}>
                        <IconTrash size={19} />
                    </Button>
                )}
            </div>
        </form>
    );
}
