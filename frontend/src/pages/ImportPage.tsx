import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { accountsApi, importApi } from '../api/ledger';
import { useApiError } from '../hooks/useApiError';
import type { Account, ImportReport, RowIssue } from '../types/ledger';
import type { TradeImportReport } from '../types/investments';
import { money, quantity } from '../utils/format';
import '../styles/AuthPage.css';
import '../styles/Investments.css';

function Issues({ title, issues }: { title: string; issues: RowIssue[] }) {
    if (issues.length === 0) return null;
    return (
        <details open={title.startsWith('Errori')}>
            <summary>
                {title} ({issues.length})
            </summary>
            <ul>
                {issues.map((i, index) => (
                    <li key={index}>
                        Riga {i.row}: {i.message}
                    </li>
                ))}
            </ul>
        </details>
    );
}

/**
 * The "Log Entrate/Uscite" tab: first a dry run that shows what would happen, then the real import. Importing the same
 * file again only adds rows that are new.
 */
function MovementsImport() {
    const [csv, setCsv] = useState<string | null>(null);
    const [fileName, setFileName] = useState('');
    const [report, setReport] = useState<ImportReport | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const onApiError = useApiError();

    const run = async (text: string, dryRun: boolean) => {
        setBusy(true);
        setError(null);
        try {
            setReport(await importApi.sheet(text, dryRun));
        } catch (err) {
            const message = onApiError(err);
            if (message) setError(message);
        } finally {
            setBusy(false);
        }
    };

    const onFile = async (file: File | undefined) => {
        if (!file) return;
        const text = await file.text();
        setFileName(file.name);
        setCsv(text);
        setReport(null);
        await run(text, true);
    };

    return (
        <section>
            <h2>Movimenti (Log Entrate/Uscite)</h2>
            <p>
                Nel foglio apri la scheda <strong>Log Entrate/Uscite</strong> e scegli File → Scarica → CSV. Poi
                caricalo qui: prima vedrai cosa verrebbe importato, senza salvare nulla.
            </p>
            <input type="file" accept=".csv,text/csv" disabled={busy} onChange={e => onFile(e.target.files?.[0])} />
            {busy && <p>Elaborazione...</p>}
            {error && <p className="error-message">{error}</p>}

            {report && (
                <section style={{ marginTop: '1.5rem' }}>
                    <h3>{report.dryRun ? `Anteprima di ${fileName}` : 'Importazione completata'}</h3>
                    <ul>
                        <li>Righe lette: {report.rowsRead}</li>
                        <li>
                            Movimenti {report.dryRun ? 'da importare' : 'importati'}: {report.transactions}
                            {report.firstDate && ` (dal ${report.firstDate} al ${report.lastDate})`}
                        </li>
                        <li>Già importati in precedenza: {report.duplicates}</li>
                        {report.newAccounts.length > 0 && <li>Nuovi conti: {report.newAccounts.join(', ')}</li>}
                        {report.newCategories.length > 0 && (
                            <li>Nuove categorie: {report.newCategories.join(', ')}</li>
                        )}
                    </ul>
                    {report.accountTotals.length > 0 && (
                        <>
                            <h3>Variazione per conto</h3>
                            <ul>
                                {report.accountTotals.map(t => (
                                    <li key={t.account}>
                                        {t.account}: {money(t.net)}
                                    </li>
                                ))}
                            </ul>
                        </>
                    )}
                    <Issues title="Errori da correggere nel foglio" issues={report.errors} />
                    <Issues title="Avvisi" issues={report.warnings} />

                    {report.dryRun ? (
                        <button
                            disabled={busy || !csv || report.errors.length > 0 || report.transactions === 0}
                            onClick={() => csv && run(csv, false)}
                        >
                            Importa {report.transactions} movimenti
                        </button>
                    ) : (
                        <p>
                            <Link to="/user/accounts">Vedi i conti</Link>. Imposta poi il saldo reale di ogni conto: i
                            saldi iniziali non sono nel foglio.
                        </p>
                    )}
                </section>
            )}
        </section>
    );
}

/**
 * The "Log Transazioni" tab: trades settle on the chosen cash account. Same flow as the movements: dry run, then the
 * real import.
 */
function TradesImport() {
    const [accounts, setAccounts] = useState<Account[] | null>(null);
    const [accountId, setAccountId] = useState('');
    const [csv, setCsv] = useState<string | null>(null);
    const [fileName, setFileName] = useState('');
    const [report, setReport] = useState<TradeImportReport | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const onApiError = useApiError();

    useEffect(() => {
        accountsApi
            .list()
            .then(list => {
                const eligible = list.filter(a => a.currency === 'EUR' && !a.archived);
                setAccounts(eligible);
                const broker = eligible.filter(a => a.type === 'BROKER');
                if (broker.length === 1) setAccountId(String(broker[0].id));
            })
            .catch(err => {
                const message = onApiError(err);
                if (message) setError(message);
            });
    }, [onApiError]);

    const run = async (text: string, account: string, dryRun: boolean) => {
        setBusy(true);
        setError(null);
        try {
            setReport(await importApi.trades(text, Number(account), dryRun));
        } catch (err) {
            const message = onApiError(err);
            if (message) setError(message);
        } finally {
            setBusy(false);
        }
    };

    const onAccount = async (value: string) => {
        setAccountId(value);
        setReport(null);
        if (csv && value) await run(csv, value, true);
    };

    const onFile = async (file: File | undefined) => {
        if (!file) return;
        const text = await file.text();
        setFileName(file.name);
        setCsv(text);
        setReport(null);
        if (accountId) await run(text, accountId, true);
    };

    const accountName = accounts?.find(a => String(a.id) === accountId)?.name ?? '';

    return (
        <section style={{ marginTop: '2.5rem' }}>
            <h2>Investimenti (Log Transazioni)</h2>
            <p>
                Scarica la scheda <strong>Log Transazioni</strong> come CSV e scegli il conto da cui sono partiti gli
                acquisti e su cui arrivano le vendite. Gli strumenti che mancano vengono creati.
            </p>
            <div className="toolbar">
                <label>
                    Conto{' '}
                    <select value={accountId} disabled={busy || !accounts} onChange={e => onAccount(e.target.value)}>
                        <option value="">—</option>
                        {accounts?.map(a => (
                            <option key={a.id} value={a.id}>
                                {a.name}
                            </option>
                        ))}
                    </select>
                </label>
                <input
                    type="file"
                    accept=".csv,text/csv"
                    disabled={busy}
                    onChange={e => onFile(e.target.files?.[0])}
                />
            </div>
            {accounts?.length === 0 && (
                <p className="muted">
                    Nessun conto in euro: importa prima i movimenti o crea il conto del broker.
                </p>
            )}
            {csv && !accountId && <p className="muted">Scegli il conto per vedere l'anteprima.</p>}
            {busy && <p>Elaborazione...</p>}
            {error && <p className="error-message">{error}</p>}

            {report && (
                <section style={{ marginTop: '1.5rem' }}>
                    <h3>
                        {report.dryRun ? `Anteprima di ${fileName} su ${accountName}` : 'Importazione completata'}
                    </h3>
                    <ul>
                        <li>Righe lette: {report.rowsRead}</li>
                        <li>
                            Operazioni {report.dryRun ? 'da importare' : 'importate'}: {report.trades}
                            {report.firstDate && ` (dal ${report.firstDate} al ${report.lastDate})`}
                        </li>
                        <li>Già importate in precedenza: {report.duplicates}</li>
                        {report.newInstruments.length > 0 && (
                            <li>Nuovi strumenti: {report.newInstruments.join(', ')}</li>
                        )}
                    </ul>
                    {report.positions.length > 0 && (
                        <>
                            <h3>Posizioni risultanti</h3>
                            <table className="data-table" style={{ width: 'auto' }}>
                                <thead>
                                    <tr>
                                        <th>Strumento</th>
                                        <th className="num">Quantità</th>
                                        <th className="num">Investito</th>
                                    </tr>
                                </thead>
                                <tbody>
                                    {report.positions.map(p => (
                                        <tr key={p.instrument}>
                                            <td>{p.instrument}</td>
                                            <td className="num">{quantity(p.quantity)}</td>
                                            <td className="num">{money(p.invested)}</td>
                                        </tr>
                                    ))}
                                </tbody>
                            </table>
                        </>
                    )}
                    <Issues title="Errori da correggere nel foglio" issues={report.errors} />
                    <Issues title="Avvisi" issues={report.warnings} />

                    {report.dryRun ? (
                        <button
                            style={{ marginTop: '1rem' }}
                            disabled={busy || !csv || !accountId || report.errors.length > 0 || report.trades === 0}
                            onClick={() => csv && run(csv, accountId, false)}
                        >
                            Importa {report.trades} operazioni
                        </button>
                    ) : (
                        <p>
                            <Link to="/user/investments">Vedi gli investimenti</Link> ·{' '}
                            <Link to="/user/instruments">controlla gli strumenti</Link> (simboli e tassazione).
                        </p>
                    )}
                </section>
            )}
        </section>
    );
}

export function ImportPage() {
    return (
        <div className="auth-container" style={{ maxWidth: '720px' }}>
            <h1>Importa dal foglio</h1>
            <p>
                <Link to="/user/accounts">Conti</Link> · <Link to="/user/investments">Investimenti</Link> ·{' '}
                <Link to="/user/instruments">Strumenti</Link>
            </p>
            <MovementsImport />
            <TradesImport />
        </div>
    );
}
