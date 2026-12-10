import { useState, type FormEvent } from 'react';
import { tradesApi } from '../api/trades';
import { useApiError } from '../hooks/useApiError';
import type { Account } from '../types/ledger';
import type { Instrument, Trade, TradeRequest, TradeSide } from '../types/investments';
import { parseDecimal, price, signedMoney, today, toInput } from '../utils/format';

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

function defaultAccountId(accounts: Account[]): string {
    if (accounts.length === 1) return String(accounts[0].id);
    const broker = accounts.find(a => a.type === 'BROKER');
    return broker ? String(broker.id) : '';
}

/**
 * Buy/sell form. A trade is entered as quantity and gross amount (as the broker shows them); the unit price is derived.
 */
export function TradeForm({ instruments, accounts, trade, onSaved, onCancel }: Props) {
    const eligible = tradeAccounts(accounts, trade?.accountId);
    const [side, setSide] = useState<TradeSide>(trade?.side ?? 'BUY');
    const [instrumentId, setInstrumentId] = useState(trade ? String(trade.instrumentId) : '');
    const [accountId, setAccountId] = useState(trade ? String(trade.accountId) : defaultAccountId(eligible));
    const [date, setDate] = useState(trade?.date ?? today());
    const [quantity, setQuantity] = useState(toInput(trade?.quantity));
    const [amount, setAmount] = useState(toInput(trade?.amount));
    const [fees, setFees] = useState(trade && trade.fees !== 0 ? toInput(trade.fees) : '');
    const [taxes, setTaxes] = useState(trade && trade.taxes !== 0 ? toInput(trade.taxes) : '');
    const [note, setNote] = useState(trade?.note ?? '');
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const onApiError = useApiError();

    const q = parseDecimal(quantity);
    const a = parseDecimal(amount);
    const f = parseDecimal(fees) ?? 0;
    const t = side === 'SELL' ? (parseDecimal(taxes) ?? 0) : 0;
    const unitPrice = q != null && q > 0 && a != null ? a / q : null;
    const cash = a == null ? null : side === 'BUY' ? -(a + f) : a - f - t;

    const sortedInstruments = [...instruments].sort((x, y) => x.name.localeCompare(y.name, 'it'));

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        setError(null);
        if (!instrumentId || !accountId) return setError('Scegli strumento e conto.');
        if (q == null || q <= 0) return setError('Quantità non valida.');
        if (a == null || a <= 0) return setError('Importo non valido.');
        if (fees.trim() !== '' && parseDecimal(fees) == null) return setError('Commissioni non valide.');
        if (side === 'SELL' && taxes.trim() !== '' && parseDecimal(taxes) == null) return setError('Tasse non valide.');

        const body: TradeRequest = {
            date,
            side,
            instrumentId: Number(instrumentId),
            accountId: Number(accountId),
            quantity: q,
            amount: a,
            fees: f,
            taxes: t,
            note: note.trim() === '' ? null : note.trim(),
        };
        setBusy(true);
        try {
            onSaved(trade ? await tradesApi.update(trade.id, body) : await tradesApi.create(body));
        } catch (err) {
            const message = onApiError(err);
            if (message) setError(message);
        } finally {
            setBusy(false);
        }
    };

    return (
        <form className="plain-form" onSubmit={submit}>
            <h3>{trade ? 'Modifica operazione' : 'Nuova operazione'}</h3>
            <div className="form-grid">
                <label>
                    Tipo
                    <select value={side} onChange={e => setSide(e.target.value as TradeSide)}>
                        <option value="BUY">Acquisto</option>
                        <option value="SELL">Vendita</option>
                    </select>
                </label>
                <label>
                    Strumento
                    <select value={instrumentId} onChange={e => setInstrumentId(e.target.value)} required>
                        <option value="">—</option>
                        {sortedInstruments.map(i => (
                            <option key={i.id} value={i.id}>
                                {i.name} ({i.isin})
                            </option>
                        ))}
                    </select>
                </label>
                <label>
                    Conto
                    <select value={accountId} onChange={e => setAccountId(e.target.value)} required>
                        <option value="">—</option>
                        {eligible.map(acc => (
                            <option key={acc.id} value={acc.id}>
                                {acc.name}
                            </option>
                        ))}
                    </select>
                </label>
                <label>
                    Data
                    <input type="date" value={date} max={today()} onChange={e => setDate(e.target.value)} required />
                </label>
                <label>
                    Quantità
                    <input inputMode="decimal" value={quantity} onChange={e => setQuantity(e.target.value)} required />
                </label>
                <label>
                    Importo lordo (€)
                    <input inputMode="decimal" value={amount} onChange={e => setAmount(e.target.value)} required />
                </label>
                <label>
                    Commissioni (€)
                    <input inputMode="decimal" value={fees} placeholder="0" onChange={e => setFees(e.target.value)} />
                </label>
                {side === 'SELL' && (
                    <label>
                        Tasse trattenute (€)
                        <input
                            inputMode="decimal"
                            value={taxes}
                            placeholder="0"
                            onChange={e => setTaxes(e.target.value)}
                        />
                    </label>
                )}
                <label className="wide">
                    Nota
                    <input value={note} maxLength={255} onChange={e => setNote(e.target.value)} />
                </label>
            </div>
            <p className="muted" style={{ marginTop: '0.75rem' }}>
                Prezzo unitario: {price(unitPrice, 'EUR')} · Movimento sul conto: {signedMoney(cash)}
            </p>
            {error && <p className="error-message">{error}</p>}
            <div className="form-actions">
                <button type="submit" disabled={busy}>
                    {busy ? 'Salvataggio...' : 'Salva'}
                </button>
                <button type="button" onClick={onCancel} disabled={busy}>
                    Annulla
                </button>
            </div>
        </form>
    );
}
