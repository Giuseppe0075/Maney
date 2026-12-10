import { useCallback, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { ApiError } from '../api/client';
import { instrumentsApi } from '../api/instruments';
import { useApiError } from '../hooks/useApiError';
import { QUOTE_REFRESH_MS, useVisiblePolling } from '../hooks/useVisiblePolling';
import type { AssetClass, Instrument, InstrumentCandidate, InstrumentRequest } from '../types/investments';
import { age, DELAY_NOTE, parseDecimal, price } from '../utils/format';
import '../styles/AuthPage.css';
import '../styles/Investments.css';

const ASSET_CLASSES: Record<AssetClass, string> = {
    EQUITY: 'Azioni',
    BOND: 'Obbligazioni',
    COMMODITY: 'Materie prime',
    MONEY_MARKET: 'Monetario',
    OTHER: 'Altro',
};

const PROVIDER_DOWN = 'Fonte prezzi non raggiungibile.';

const ISIN_PATTERN = /^[A-Z]{2}[A-Z0-9]{9}[0-9]$/;

/** Tax rate fraction (0.26) as an editable percent ("26"). */
const taxPercent = (rate: number) => String(Math.round(rate * 10_000) / 100).replace('.', ',');

interface FormProps {
    /** The instrument being edited; absent for a new one. */
    instrument?: Instrument;
    onSaved: (instrument: Instrument) => void;
    onCancel: () => void;
}

/**
 * Add or edit an instrument. Prices come by ISIN; the lookup may fill venue, currency and an optional symbol, and every
 * field can also be typed by hand (an empty lookup just means manual entry).
 */
function InstrumentForm({ instrument, onSaved, onCancel }: FormProps) {
    const [query, setQuery] = useState('');
    const [candidates, setCandidates] = useState<InstrumentCandidate[] | null>(null);
    const [lookupError, setLookupError] = useState<string | null>(null);
    const [searching, setSearching] = useState(false);
    const [isin, setIsin] = useState(instrument?.isin ?? '');
    const [name, setName] = useState(instrument?.name ?? '');
    const [symbol, setSymbol] = useState(instrument?.symbol ?? '');
    const [exchange, setExchange] = useState(instrument?.exchange ?? '');
    const [currency, setCurrency] = useState(instrument?.currency ?? 'EUR');
    const [assetClass, setAssetClass] = useState<AssetClass>(instrument?.assetClass ?? 'EQUITY');
    const [tax, setTax] = useState(instrument ? taxPercent(instrument.taxRate) : '26');
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const onApiError = useApiError();

    const search = async () => {
        const q = query.trim();
        if (!q) return;
        setSearching(true);
        setLookupError(null);
        setCandidates(null);
        try {
            setCandidates(await instrumentsApi.lookup(q));
        } catch (err) {
            if (err instanceof ApiError && err.status === 503) {
                setLookupError(`${PROVIDER_DOWN} Inserisci i dati a mano.`);
            } else {
                const message = onApiError(err);
                if (message) setLookupError(message);
            }
        } finally {
            setSearching(false);
        }
    };

    const use = (c: InstrumentCandidate) => {
        if (c.symbol) setSymbol(c.symbol);
        if (c.exchange) setExchange(c.exchange);
        if (c.currency) setCurrency(c.currency);
        if (!name.trim() && c.name) setName(c.name);
        const q = query.trim().toUpperCase();
        if (!instrument && !isin.trim() && ISIN_PATTERN.test(q)) setIsin(q);
    };

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        setError(null);
        const taxPct = parseDecimal(tax);
        if (taxPct == null || taxPct < 0 || taxPct > 100) return setError('Tassazione non valida (0–100%).');
        const body: InstrumentRequest = {
            isin: isin.trim().toUpperCase(),
            name: name.trim(),
            symbol: symbol.trim() || null,
            exchange: exchange.trim() || null,
            currency: currency.trim().toUpperCase(),
            assetClass,
            taxRate: Number((taxPct / 100).toFixed(6)),
        };
        setBusy(true);
        try {
            onSaved(
                instrument ? await instrumentsApi.update(instrument.id, body) : await instrumentsApi.create(body),
            );
        } catch (err) {
            const message = onApiError(err);
            if (message) setError(message);
        } finally {
            setBusy(false);
        }
    };

    return (
        <form className="plain-form" onSubmit={submit}>
            <h3>{instrument ? `Modifica ${instrument.name}` : 'Nuovo strumento'}</h3>
            <div className="toolbar" style={{ marginTop: 0 }}>
                <input
                    placeholder="Cerca per ISIN o nome"
                    value={query}
                    onChange={e => setQuery(e.target.value)}
                    onKeyDown={e => {
                        if (e.key === 'Enter') {
                            e.preventDefault();
                            void search();
                        }
                    }}
                    style={{ flex: 1, minWidth: '14rem' }}
                />
                <button type="button" onClick={search} disabled={searching || !query.trim()}>
                    {searching ? 'Ricerca...' : 'Cerca'}
                </button>
            </div>
            {lookupError && <p className="error-message">{lookupError}</p>}
            {candidates && candidates.length === 0 && <p className="muted">Nessun risultato: inserisci i dati a mano.</p>}
            {candidates && candidates.length > 0 && (
                <div className="table-scroll" style={{ marginTop: '0.5rem' }}>
                    <table className="data-table">
                        <thead>
                            <tr>
                                <th>Simbolo</th>
                                <th>Nome</th>
                                <th>Borsa</th>
                                <th>Valuta</th>
                                <th>Tipo</th>
                                <th />
                            </tr>
                        </thead>
                        <tbody>
                            {candidates.map((c, index) => (
                                <tr key={index}>
                                    <td>{c.symbol ?? '—'}</td>
                                    <td>{c.name}</td>
                                    <td>{c.exchange}</td>
                                    <td>{c.currency}</td>
                                    <td>{c.type}</td>
                                    <td className="actions">
                                        <button type="button" onClick={() => use(c)}>
                                            Usa
                                        </button>
                                    </td>
                                </tr>
                            ))}
                        </tbody>
                    </table>
                </div>
            )}

            <div className="form-grid" style={{ marginTop: '1rem' }}>
                <label>
                    ISIN
                    <input
                        value={isin}
                        onChange={e => setIsin(e.target.value)}
                        maxLength={12}
                        minLength={12}
                        disabled={instrument !== undefined}
                        required
                    />
                </label>
                <label className="wide">
                    Nome
                    <input value={name} onChange={e => setName(e.target.value)} maxLength={255} required />
                </label>
                <label>
                    Simbolo (opzionale)
                    <input value={symbol} onChange={e => setSymbol(e.target.value)} />
                </label>
                <label>
                    Borsa
                    <input value={exchange} onChange={e => setExchange(e.target.value)} />
                </label>
                <label>
                    Valuta della quotazione
                    <input value={currency} maxLength={3} onChange={e => setCurrency(e.target.value)} required />
                </label>
                <label>
                    Classe
                    <select value={assetClass} onChange={e => setAssetClass(e.target.value as AssetClass)}>
                        {Object.entries(ASSET_CLASSES).map(([value, label]) => (
                            <option key={value} value={value}>
                                {label}
                            </option>
                        ))}
                    </select>
                </label>
                <label>
                    Tassazione (%)
                    <input inputMode="decimal" value={tax} onChange={e => setTax(e.target.value)} required />
                </label>
            </div>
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

/** The instrument catalog with latest quotes: add (with provider lookup), edit, delete and refresh now. */
export function InstrumentsPage() {
    const [instruments, setInstruments] = useState<Instrument[] | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [editing, setEditing] = useState<Instrument | 'new' | null>(null);
    const [busyId, setBusyId] = useState<number | null>(null);
    /** Failure of the periodic list reload; kept apart from action errors so a later reload doesn't hide those. */
    const [listError, setListError] = useState<string | null>(null);
    const [now, setNow] = useState(() => Date.now());
    const requestSeq = useRef(0);
    const onApiError = useApiError();

    // Reloading the list is also what makes the backend refresh stale quotes.
    const loadInstruments = useCallback(async () => {
        const seq = ++requestSeq.current;
        try {
            const list = await instrumentsApi.list();
            if (seq !== requestSeq.current) return; // a newer request is in flight
            setInstruments(list);
            setListError(null);
        } catch (err) {
            const message = onApiError(err);
            if (seq === requestSeq.current && message) setListError(message);
        } finally {
            if (seq === requestSeq.current) setNow(Date.now());
        }
    }, [onApiError]);

    useVisiblePolling(loadInstruments, QUOTE_REFRESH_MS);

    /** Drops the answer of a list reload already in flight: it may predate this change. */
    const discardPendingLoad = () => {
        requestSeq.current++;
    };

    const replace = (updated: Instrument) => {
        discardPendingLoad();
        setInstruments(list => {
            const rest = (list ?? []).filter(i => i.id !== updated.id);
            return [...rest, updated];
        });
    };

    const onSaved = (saved: Instrument) => {
        replace(saved);
        setEditing(null);
    };

    const refresh = async (instrument: Instrument) => {
        setBusyId(instrument.id);
        setError(null);
        try {
            // The age of the new quote shows as "ora" (age() clamps); the next poll moves it on.
            replace(await instrumentsApi.refresh(instrument.id));
        } catch (err) {
            if (err instanceof ApiError && err.status === 503) setError(PROVIDER_DOWN);
            else {
                const message = onApiError(err);
                if (message) setError(message);
            }
        } finally {
            setBusyId(null);
        }
    };

    const remove = async (instrument: Instrument) => {
        if (!window.confirm(`Eliminare ${instrument.name}?`)) return;
        setBusyId(instrument.id);
        setError(null);
        try {
            await instrumentsApi.delete(instrument.id);
            discardPendingLoad();
            setInstruments(list => (list ?? []).filter(i => i.id !== instrument.id));
        } catch (err) {
            const message = onApiError(err);
            if (message) setError(message);
        } finally {
            setBusyId(null);
        }
    };

    const sorted = instruments ? [...instruments].sort((a, b) => a.name.localeCompare(b.name, 'it')) : null;

    return (
        <div className="wide-container">
            <h1>Strumenti</h1>
            <p className="page-links">
                <Link to="/user/investments">Investimenti</Link> · <Link to="/user/accounts">Conti</Link> ·{' '}
                <Link to="/user/import">Importa dal foglio</Link>
            </p>

            {listError && <p className="error-message">{listError}</p>}
            {error && <p className="error-message">{error}</p>}
            {editing === null ? (
                <button onClick={() => setEditing('new')}>Aggiungi strumento</button>
            ) : (
                <InstrumentForm
                    key={editing === 'new' ? 'new' : editing.id}
                    instrument={editing === 'new' ? undefined : editing}
                    onSaved={onSaved}
                    onCancel={() => setEditing(null)}
                />
            )}

            {!sorted && !listError && <p>Caricamento...</p>}
            {sorted && sorted.length === 0 && <p>Nessuno strumento.</p>}
            {sorted && sorted.length > 0 && <p className="muted" style={{ marginTop: '1rem' }}>{DELAY_NOTE}</p>}
            {sorted && sorted.length > 0 && (
                <div className="table-scroll" style={{ marginTop: '1rem' }}>
                    <table className="data-table">
                        <thead>
                            <tr>
                                <th>Nome</th>
                                <th>Simbolo</th>
                                <th>Classe</th>
                                <th className="num">Tassazione</th>
                                <th className="num">Ultima quotazione</th>
                                <th>Aggiornata</th>
                                <th />
                            </tr>
                        </thead>
                        <tbody>
                            {sorted.map(i => (
                                <tr key={i.id}>
                                    <td>
                                        {i.name}
                                        <div className="muted">{i.isin}</div>
                                    </td>
                                    <td>
                                        {i.symbol ?? '—'}
                                        {i.exchange && <div className="muted">{i.exchange}</div>}
                                    </td>
                                    <td>{ASSET_CLASSES[i.assetClass] ?? i.assetClass}</td>
                                    <td className="num">{taxPercent(i.taxRate)}%</td>
                                    <td className="num">
                                        {price(i.quote?.price, i.quote?.currency ?? i.currency)}
                                        {i.quote?.source && <div className="muted">{i.quote.source}</div>}
                                    </td>
                                    <td title={i.quote ? new Date(i.quote.quotedAt).toLocaleString('it-IT') : undefined}>
                                        {age(i.quote?.quotedAt, now)}
                                    </td>
                                    <td className="actions">
                                        <button
                                            onClick={() => refresh(i)}
                                            disabled={busyId !== null}
                                        >
                                            {busyId === i.id ? '...' : 'Aggiorna ora'}
                                        </button>
                                        <button onClick={() => {
                                                setEditing(i);
                                                window.scrollTo({ top: 0, behavior: 'smooth' });
                                            }} disabled={busyId !== null}>
                                            Modifica
                                        </button>
                                        <button onClick={() => remove(i)} disabled={busyId !== null}>
                                            Elimina
                                        </button>
                                    </td>
                                </tr>
                            ))}
                        </tbody>
                    </table>
                </div>
            )}
        </div>
    );
}
