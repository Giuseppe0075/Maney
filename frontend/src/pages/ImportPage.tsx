import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { importApi } from '../api/ledger';
import { ApiError } from '../api/client';
import type { ImportReport, RowIssue } from '../types/ledger';
import '../styles/AuthPage.css';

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
 * Imports the spreadsheet's "Log Entrate/Uscite" tab: first a dry run that shows what would happen, then the real
 * import. Importing the same file again only adds rows that are new.
 */
export function ImportPage() {
    const [csv, setCsv] = useState<string | null>(null);
    const [fileName, setFileName] = useState('');
    const [report, setReport] = useState<ImportReport | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const navigate = useNavigate();

    const run = async (text: string, dryRun: boolean) => {
        setBusy(true);
        setError(null);
        try {
            setReport(await importApi.sheet(text, dryRun));
        } catch (err) {
            if (err instanceof ApiError && err.isUnauthorized) navigate('/login');
            else setError(err instanceof Error ? err.message : 'Errore');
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
        <div className="auth-container">
            <h1>Importa dal foglio</h1>
            <p>
                Nel foglio apri la scheda <strong>Log Entrate/Uscite</strong> e scegli File → Scarica → CSV. Poi
                caricalo qui: prima vedrai cosa verrebbe importato, senza salvare nulla.
            </p>
            <input type="file" accept=".csv,text/csv" disabled={busy} onChange={e => onFile(e.target.files?.[0])} />
            {busy && <p>Elaborazione...</p>}
            {error && <p className="error-message">{error}</p>}

            {report && (
                <section style={{ marginTop: '1.5rem' }}>
                    <h2>{report.dryRun ? `Anteprima di ${fileName}` : 'Importazione completata'}</h2>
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
                                        {t.account}: {t.net.toLocaleString('it-IT', { style: 'currency', currency: 'EUR' })}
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
        </div>
    );
}
