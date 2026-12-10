import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { accountsApi } from '../api/ledger';
import { ApiError } from '../api/client';
import type { Account } from '../types/ledger';
import '../styles/AuthPage.css';

const money = (amount: number, currency: string) =>
    new Intl.NumberFormat('it-IT', { style: 'currency', currency }).format(amount);

/** Read-only list of accounts and balances (the full UI comes in Phase 2). */
export function AccountsPage() {
    const [accounts, setAccounts] = useState<Account[] | null>(null);
    const [error, setError] = useState<string | null>(null);
    const navigate = useNavigate();

    useEffect(() => {
        accountsApi
            .list()
            .then(setAccounts)
            .catch(err => {
                if (err instanceof ApiError && err.isUnauthorized) navigate('/login');
                else setError(err instanceof Error ? err.message : 'Errore');
            });
    }, [navigate]);

    if (error) return <div className="auth-container error-message">{error}</div>;
    if (!accounts) return <div className="auth-container">Caricamento...</div>;

    return (
        <div className="auth-container">
            <h1>Conti</h1>
            {accounts.length === 0 ? (
                <p>
                    Nessun conto. <Link to="/user/import">Importa il foglio</Link> per crearli.
                </p>
            ) : (
                <table style={{ width: '100%', borderCollapse: 'collapse' }}>
                    <tbody>
                        {accounts.map(a => (
                            <tr key={a.id} style={{ opacity: a.archived ? 0.5 : 1 }}>
                                <td style={{ padding: '0.4rem 0' }}>{a.name}</td>
                                <td style={{ textAlign: 'right' }}>{money(a.balance, a.currency)}</td>
                            </tr>
                        ))}
                    </tbody>
                </table>
            )}
            <p style={{ marginTop: '1.5rem' }}>
                <Link to="/user/import">Importa dal foglio</Link> · <Link to="/user/investments">Investimenti</Link> ·{' '}
                <Link to="/user/instruments">Strumenti</Link> · <Link to="/user/portfolio">Portafoglio</Link>
            </p>
        </div>
    );
}
