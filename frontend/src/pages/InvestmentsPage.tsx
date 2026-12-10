import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { holdingsApi } from '../api/trades';
import { instrumentsApi } from '../api/instruments';
import { accountsApi } from '../api/ledger';
import { useApiError } from '../hooks/useApiError';
import { TradeForm } from '../components/TradeForm';
import { TradeList } from '../components/TradeList';
import type { Account } from '../types/ledger';
import type { Holdings, Instrument, Position, Trade } from '../types/investments';
import { age, DELAY_NOTE, gainClass, money, pct, price, quantity, signedMoney, signedPct } from '../utils/format';
import '../styles/AuthPage.css';
import '../styles/Investments.css';

const REFRESH_MS = 60_000;

function Total({ label, children }: { label: string; children: ReactNode }) {
    return (
        <div className="total-card">
            <div className="label">{label}</div>
            <div className="value">{children}</div>
        </div>
    );
}

function Totals({ holdings }: { holdings: Holdings }) {
    const t = holdings.totals;
    return (
        <div className="totals">
            <Total label="Costo di carico">{money(t.costBasis)}</Total>
            <Total label="Valore di mercato">{money(t.marketValue)}</Total>
            <Total label="Guadagno non realizzato">
                <span className={gainClass(t.unrealizedGain)}>
                    {signedMoney(t.unrealizedGain)} <small>{signedPct(t.unrealizedGainPct)}</small>
                </span>
            </Total>
            <Total label="Tasse stimate">{money(t.estimatedTax)}</Total>
            <Total label="Guadagno netto">
                <span className={gainClass(t.netGain)}>{signedMoney(t.netGain)}</span>
            </Total>
            <Total label="Variazione di oggi">
                <span className={gainClass(t.dayChange)}>{signedMoney(t.dayChange)}</span>
            </Total>
            <Total label="Guadagno realizzato">
                <span className={gainClass(t.realizedGain)}>{signedMoney(t.realizedGain)}</span>
            </Total>
        </div>
    );
}

function PositionRow({ p, showRealized, now }: { p: Position; showRealized: boolean; now: number }) {
    const foreign = p.quoteCurrency != null && p.quoteCurrency !== 'EUR';
    return (
        <tr className={p.quantity === 0 ? 'closed' : undefined}>
            <td>
                {p.name}
                <div className="muted">
                    {p.isin}
                    {p.symbol && ` · ${p.symbol}`}
                </div>
            </td>
            <td className="num">{quantity(p.quantity)}</td>
            <td className="num">{price(p.averageCost, 'EUR')}</td>
            <td className="num">{money(p.costBasis)}</td>
            <td className="num" title={p.quotedAt ? `Quotazione ${age(p.quotedAt, now)}` : 'Nessuna quotazione'}>
                {price(p.quotePrice, p.quoteCurrency)}
                {foreign && <div className="muted">{price(p.price, 'EUR')}</div>}
            </td>
            <td className="num">{money(p.marketValue)}</td>
            <td className={`num ${gainClass(p.unrealizedGain) ?? ''}`}>
                {signedMoney(p.unrealizedGain)}
                <div>{signedPct(p.unrealizedGainPct)}</div>
            </td>
            <td className={`num ${gainClass(p.dayChange) ?? ''}`}>
                {signedMoney(p.dayChange)}
                <div>{signedPct(p.dayChangePct)}</div>
            </td>
            <td className="num">{pct(p.weightPct)}</td>
            {showRealized && (
                <td className={`num ${gainClass(p.realizedGain) ?? ''}`}>
                    {signedMoney(p.realizedGain)}
                    {p.realizedTaxes !== 0 && <div className="muted">tasse {money(p.realizedTaxes)}</div>}
                </td>
            )}
        </tr>
    );
}

/**
 * Holdings with live values, refreshed every minute while the tab is visible, plus the trades that make them up.
 */
export function InvestmentsPage() {
    const [holdings, setHoldings] = useState<Holdings | null>(null);
    const [holdingsError, setHoldingsError] = useState<string | null>(null);
    const [includeClosed, setIncludeClosed] = useState(false);
    const [now, setNow] = useState(() => Date.now());
    const [instruments, setInstruments] = useState<Instrument[] | null>(null);
    const [accounts, setAccounts] = useState<Account[]>([]);
    const [refError, setRefError] = useState<string | null>(null);
    /** null: form closed; 'new': new trade; otherwise the trade being edited. */
    const [editing, setEditing] = useState<Trade | 'new' | null>(null);
    const [tradesVersion, setTradesVersion] = useState(0);
    const requestSeq = useRef(0);
    const onApiError = useApiError();

    const loadHoldings = useCallback(async () => {
        const seq = ++requestSeq.current;
        try {
            const result = await holdingsApi.get(includeClosed);
            if (seq !== requestSeq.current) return; // a newer request is in flight
            setHoldings(result);
            setHoldingsError(null);
        } catch (err) {
            const message = onApiError(err);
            if (seq === requestSeq.current && message) setHoldingsError(message);
        } finally {
            if (seq === requestSeq.current) setNow(Date.now());
        }
    }, [includeClosed, onApiError]);

    // Poll only while the tab is visible; refresh at once when it becomes visible again.
    useEffect(() => {
        let timer: number | undefined;
        const stop = () => {
            if (timer !== undefined) window.clearInterval(timer);
            timer = undefined;
        };
        const start = () => {
            stop();
            void loadHoldings();
            timer = window.setInterval(() => void loadHoldings(), REFRESH_MS);
        };
        const onVisibility = () => (document.visibilityState === 'visible' ? start() : stop());
        onVisibility();
        document.addEventListener('visibilitychange', onVisibility);
        return () => {
            stop();
            document.removeEventListener('visibilitychange', onVisibility);
        };
    }, [loadHoldings]);

    useEffect(() => {
        Promise.all([instrumentsApi.list(), accountsApi.list()])
            .then(([instrumentList, accountList]) => {
                setInstruments(instrumentList);
                setAccounts(accountList);
            })
            .catch(err => {
                const message = onApiError(err);
                if (message) setRefError(message);
            });
    }, [onApiError]);

    const tradesChanged = () => {
        setTradesVersion(v => v + 1);
        void loadHoldings();
    };

    const onSaved = () => {
        setEditing(null);
        tradesChanged();
    };

    const onEdit = (trade: Trade) => {
        setEditing(trade);
        window.scrollTo({ top: document.getElementById('trades')?.offsetTop ?? 0, behavior: 'smooth' });
    };

    return (
        <div className="wide-container">
            <h1>Investimenti</h1>
            <p className="page-links">
                <Link to="/user/instruments">Strumenti</Link> · <Link to="/user/accounts">Conti</Link> ·{' '}
                <Link to="/user/import">Importa dal foglio</Link> · <Link to="/user/portfolio">Portafoglio</Link>
            </p>

            {holdingsError && <p className="error-message">{holdingsError}</p>}
            {!holdings && !holdingsError && <p>Caricamento...</p>}
            {holdings && (
                <>
                    <p className="muted">
                        {holdings.lastQuoteAt
                            ? `Quotazioni: aggiornato ${age(holdings.lastQuoteAt, now)}`
                            : 'Nessuna quotazione disponibile'}
                        {holdings.refreshing && ' · aggiornamento prezzi…'} · {DELAY_NOTE}
                    </p>
                    <Totals holdings={holdings} />

                    <div className="toolbar">
                        <label>
                            <input
                                type="checkbox"
                                checked={includeClosed}
                                onChange={e => setIncludeClosed(e.target.checked)}
                            />{' '}
                            Mostra posizioni chiuse
                        </label>
                    </div>
                    {holdings.positions.length === 0 ? (
                        <p>
                            Nessuna posizione. Aggiungi gli <Link to="/user/instruments">strumenti</Link> e registra
                            un'operazione, oppure <Link to="/user/import">importa il Log Transazioni</Link>.
                        </p>
                    ) : (
                        <div className="table-scroll">
                            <table className="data-table">
                                <thead>
                                    <tr>
                                        <th>Strumento</th>
                                        <th className="num">Quantità</th>
                                        <th className="num">Prezzo medio</th>
                                        <th className="num">Costo</th>
                                        <th className="num">Prezzo</th>
                                        <th className="num">Valore</th>
                                        <th className="num">Guadagno</th>
                                        <th className="num">Oggi</th>
                                        <th className="num">Peso</th>
                                        {includeClosed && <th className="num">Realizzato</th>}
                                    </tr>
                                </thead>
                                <tbody>
                                    {holdings.positions.map(p => (
                                        <PositionRow key={p.instrumentId} p={p} showRealized={includeClosed} now={now} />
                                    ))}
                                </tbody>
                            </table>
                        </div>
                    )}
                </>
            )}

            <h2 id="trades">Operazioni</h2>
            {refError && <p className="error-message">{refError}</p>}
            {editing === null ? (
                <button onClick={() => setEditing('new')} disabled={!instruments || instruments.length === 0}>
                    Nuova operazione
                </button>
            ) : (
                <TradeForm
                    key={editing === 'new' ? 'new' : editing.id}
                    instruments={instruments ?? []}
                    accounts={accounts}
                    trade={editing === 'new' ? undefined : editing}
                    onSaved={onSaved}
                    onCancel={() => setEditing(null)}
                />
            )}
            {instruments?.length === 0 && (
                <p className="muted">
                    Per registrare un'operazione aggiungi prima uno <Link to="/user/instruments">strumento</Link>.
                </p>
            )}
            <TradeList
                instruments={instruments ?? []}
                accounts={accounts}
                version={tradesVersion}
                onEdit={onEdit}
                onChanged={tradesChanged}
            />
        </div>
    );
}
