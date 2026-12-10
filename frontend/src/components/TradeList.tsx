import { useEffect, useState } from 'react';
import { tradesApi } from '../api/trades';
import { useApiError } from '../hooks/useApiError';
import type { Account, PageResponse } from '../types/ledger';
import type { Instrument, Trade } from '../types/investments';
import { date, money, price, quantity } from '../utils/format';

const PAGE_SIZE = 20;

interface Props {
    instruments: Instrument[];
    accounts: Account[];
    /** Changes whenever trades were added or edited elsewhere, to reload the list. */
    version: number;
    onEdit: (trade: Trade) => void;
    /** Called after a trade was deleted. */
    onChanged: () => void;
}

/** Trades, newest first, with paging, edit and delete. */
export function TradeList({ instruments, accounts, version, onEdit, onChanged }: Props) {
    const [page, setPage] = useState(0);
    const [data, setData] = useState<PageResponse<Trade> | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [busyId, setBusyId] = useState<number | null>(null);
    const onApiError = useApiError();

    useEffect(() => {
        let cancelled = false;
        tradesApi
            .list({ page, size: PAGE_SIZE })
            .then(result => {
                if (cancelled) return;
                setData(result);
                setError(null);
            })
            .catch(err => {
                const message = onApiError(err);
                if (!cancelled && message) setError(message);
            });
        return () => {
            cancelled = true;
        };
    }, [page, version, onApiError]);

    const instrumentName = (id: number) => instruments.find(i => i.id === id)?.name ?? `#${id}`;
    const accountName = (id: number) => accounts.find(a => a.id === id)?.name ?? `#${id}`;

    const remove = async (trade: Trade) => {
        const what = `${trade.side === 'BUY' ? 'acquisto' : 'vendita'} di ${instrumentName(trade.instrumentId)} del ${date(trade.date)}`;
        if (!window.confirm(`Eliminare ${what}? Il movimento sul conto viene eliminato con l'operazione.`)) return;
        setBusyId(trade.id);
        setError(null);
        try {
            await tradesApi.delete(trade.id);
            // Stay on this page unless it was the last trade on it.
            if (data && data.items.length === 1 && page > 0) setPage(page - 1);
            onChanged();
        } catch (err) {
            const message = onApiError(err);
            if (message) setError(message);
        } finally {
            setBusyId(null);
        }
    };

    if (!data) return error ? <p className="error-message">{error}</p> : <p>Caricamento...</p>;

    return (
        <>
            {error && <p className="error-message">{error}</p>}
            {data.items.length === 0 ? (
                <p>Nessuna operazione.</p>
            ) : (
                <div className="table-scroll">
                    <table className="data-table">
                        <thead>
                            <tr>
                                <th>Data</th>
                                <th>Tipo</th>
                                <th>Strumento</th>
                                <th className="num">Quantità</th>
                                <th className="num">Importo</th>
                                <th className="num">Prezzo</th>
                                <th className="num">Commissioni</th>
                                <th className="num">Tasse</th>
                                <th className="num">Movimento</th>
                                <th>Conto</th>
                                <th>Nota</th>
                                <th />
                            </tr>
                        </thead>
                        <tbody>
                            {data.items.map(t => (
                                <tr key={t.id}>
                                    <td>{date(t.date)}</td>
                                    <td>{t.side === 'BUY' ? 'Acquisto' : 'Vendita'}</td>
                                    <td>{instrumentName(t.instrumentId)}</td>
                                    <td className="num">{quantity(t.quantity)}</td>
                                    <td className="num">{money(t.amount)}</td>
                                    <td className="num">{price(t.unitPrice, 'EUR')}</td>
                                    <td className="num">{money(t.fees)}</td>
                                    <td className="num">{money(t.taxes)}</td>
                                    <td className={`num ${t.side === 'BUY' ? 'loss' : 'gain'}`}>
                                        {money(t.side === 'BUY' ? -t.cashAmount : t.cashAmount)}
                                    </td>
                                    <td>{accountName(t.accountId)}</td>
                                    <td>{t.note}</td>
                                    <td className="actions">
                                        <button onClick={() => onEdit(t)} disabled={busyId !== null}>
                                            Modifica
                                        </button>
                                        <button onClick={() => remove(t)} disabled={busyId !== null}>
                                            Elimina
                                        </button>
                                    </td>
                                </tr>
                            ))}
                        </tbody>
                    </table>
                </div>
            )}
            {data.totalPages > 1 && (
                <div className="toolbar">
                    <button onClick={() => setPage(page - 1)} disabled={page === 0}>
                        ← Più recenti
                    </button>
                    <span className="muted">
                        Pagina {page + 1} di {data.totalPages} ({data.totalItems} operazioni)
                    </span>
                    <button onClick={() => setPage(page + 1)} disabled={page + 1 >= data.totalPages}>
                        Meno recenti →
                    </button>
                </div>
            )}
        </>
    );
}
