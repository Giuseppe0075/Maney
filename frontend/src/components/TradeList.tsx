import { useEffect, useRef, useState } from 'react';
import { ActionIcon, Badge, Group, Pagination, Stack, Table, Text, Tooltip, VisuallyHidden } from '@mantine/core';
import { modals } from '@mantine/modals';
import { IconPencil, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { tradesApi } from '../api/trades';
import { useApiError } from '../hooks/useApiError';
import type { Account, PageResponse } from '../types/ledger';
import type { Instrument, Trade } from '../types/investments';
import { addDays, useFormat } from '../utils/format';
import { pageOfItem } from '../utils/paging';
import { Empty, ErrorAlert, LoadingState } from './states';

const PAGE_SIZE = 20;
/** The API's largest page: one request lists a whole day of trades. */
const SAME_DAY_LIMIT = 200;

interface Props {
    instruments: Instrument[];
    accounts: Account[];
    /** Changes whenever trades were added or edited elsewhere, to reload the list. */
    version: number;
    onEdit: (trade: Trade) => void;
    /** Called after a trade was deleted. */
    onChanged: () => void;
    /** A trade to show and highlight (from a link in Movimenti): the list opens on its page and scrolls to it. */
    highlightId?: number | null;
}

/** Trades, newest first, with paging, edit and delete. */
export function TradeList({ instruments, accounts, version, onEdit, onChanged, highlightId }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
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

    // Newest first (date, then id descending): the trades dated after the highlighted one, plus those of the same day
    // with a higher id, come before it, which gives its page.
    useEffect(() => {
        if (highlightId == null) return;
        let cancelled = false;
        tradesApi
            .get(highlightId)
            .then(trade =>
                Promise.all([
                    tradesApi.list({ from: addDays(trade.date, 1), size: 1 }),
                    tradesApi.list({ from: trade.date, to: trade.date, size: SAME_DAY_LIMIT }),
                ]),
            )
            .then(([newer, sameDay]) => {
                if (cancelled) return;
                const ids = sameDay.items.map(trade => trade.id);
                setPage(pageOfItem(newer.totalItems, ids, highlightId, PAGE_SIZE));
            })
            .catch(err => {
                const message = onApiError(err);
                if (!cancelled && message) setError(message);
            });
        return () => {
            cancelled = true;
        };
    }, [highlightId, onApiError]);

    const highlightRow = useRef<HTMLTableRowElement | null>(null);
    const highlightShown = data?.items.some(trade => trade.id === highlightId) ?? false;
    useEffect(() => {
        if (!highlightShown) return;
        const row = highlightRow.current;
        if (!row) return;
        // The holdings above load on their own and push the list down: keep the row in view until the layout settles.
        const scroll = () => row.scrollIntoView({ block: 'center' });
        scroll();
        const observer = new ResizeObserver(scroll);
        observer.observe(document.body);
        const stop = () => observer.disconnect();
        const timer = window.setTimeout(stop, 3000);
        window.addEventListener('wheel', stop, { once: true });
        window.addEventListener('touchstart', stop, { once: true });
        return () => {
            stop();
            window.clearTimeout(timer);
            window.removeEventListener('wheel', stop);
            window.removeEventListener('touchstart', stop);
        };
    }, [highlightShown]);

    const instrumentName = (id: number) => instruments.find(i => i.id === id)?.name ?? `#${id}`;
    const accountName = (id: number | null) =>
        id == null ? t('trades.form.noAccount') : (accounts.find(a => a.id === id)?.name ?? `#${id}`);

    const remove = (trade: Trade) =>
        modals.openConfirmModal({
            title: t('trades.deleteTitle'),
            children: (
                <Text size="sm">
                    {t('trades.deleteConfirm', {
                        side: t(`kinds.${trade.side}`),
                        instrument: instrumentName(trade.instrumentId),
                        date: fmt.date(trade.date),
                    })}
                </Text>
            ),
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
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
            },
        });

    if (!data) return error ? <ErrorAlert message={error} /> : <LoadingState />;

    return (
        <Stack gap="sm">
            {error && <ErrorAlert message={error} />}
            {data.items.length === 0 ? (
                <Empty title={t('trades.empty')} />
            ) : (
                <Table.ScrollContainer minWidth={1000}>
                    <Table striped highlightOnHover verticalSpacing="xs">
                        <Table.Thead>
                            <Table.Tr>
                                <Table.Th>{t('trades.columns.date')}</Table.Th>
                                <Table.Th>{t('trades.columns.side')}</Table.Th>
                                <Table.Th>{t('trades.columns.instrument')}</Table.Th>
                                <Table.Th ta="right">{t('trades.columns.quantity')}</Table.Th>
                                <Table.Th ta="right">{t('trades.columns.amount')}</Table.Th>
                                <Table.Th ta="right">{t('trades.columns.price')}</Table.Th>
                                <Table.Th ta="right">{t('trades.columns.fees')}</Table.Th>
                                <Table.Th ta="right">{t('trades.columns.taxes')}</Table.Th>
                                <Table.Th ta="right">{t('trades.columns.cash')}</Table.Th>
                                <Table.Th>{t('trades.columns.account')}</Table.Th>
                                <Table.Th>{t('trades.columns.note')}</Table.Th>
                                <Table.Th>
                                    <VisuallyHidden>{t('common.actions')}</VisuallyHidden>
                                </Table.Th>
                            </Table.Tr>
                        </Table.Thead>
                        <Table.Tbody>
                            {data.items.map(trade => (
                                <Table.Tr
                                    key={trade.id}
                                    ref={trade.id === highlightId ? highlightRow : undefined}
                                    bg={trade.id === highlightId ? 'var(--mantine-color-yellow-light)' : undefined}
                                    aria-current={trade.id === highlightId ? 'true' : undefined}
                                >
                                    <Table.Td>{fmt.date(trade.date)}</Table.Td>
                                    <Table.Td>
                                        <Badge variant="light" color={trade.side === 'BUY' ? 'blue' : 'grape'} miw="max-content">
                                            {t(`kinds.${trade.side}`)}
                                        </Badge>
                                    </Table.Td>
                                    <Table.Td>{instrumentName(trade.instrumentId)}</Table.Td>
                                    <Table.Td ta="right">{fmt.quantity(trade.quantity)}</Table.Td>
                                    <Table.Td ta="right">{fmt.tradeMoney(trade.amount)}</Table.Td>
                                    <Table.Td ta="right">{fmt.price(trade.unitPrice, 'EUR')}</Table.Td>
                                    <Table.Td ta="right">{fmt.tradeMoney(trade.fees)}</Table.Td>
                                    <Table.Td ta="right">{fmt.tradeMoney(trade.taxes)}</Table.Td>
                                    <Table.Td ta="right" c={trade.side === 'BUY' ? 'red' : 'teal'}>
                                        {fmt.tradeMoney(trade.side === 'BUY' ? -trade.cashAmount : trade.cashAmount, true)}
                                    </Table.Td>
                                    <Table.Td>{accountName(trade.accountId)}</Table.Td>
                                    <Table.Td>{trade.note}</Table.Td>
                                    <Table.Td>
                                        <Group gap={4} wrap="nowrap">
                                            <Tooltip label={t('common.edit')}>
                                                <ActionIcon
                                                    variant="subtle"
                                                    color="gray"
                                                    onClick={() => onEdit(trade)}
                                                    disabled={busyId !== null}
                                                    aria-label={t('common.edit')}
                                                >
                                                    <IconPencil size={16} />
                                                </ActionIcon>
                                            </Tooltip>
                                            <Tooltip label={t('common.delete')}>
                                                <ActionIcon
                                                    variant="subtle"
                                                    color="red"
                                                    onClick={() => remove(trade)}
                                                    disabled={busyId !== null}
                                                    aria-label={t('common.delete')}
                                                >
                                                    <IconTrash size={16} />
                                                </ActionIcon>
                                            </Tooltip>
                                        </Group>
                                    </Table.Td>
                                </Table.Tr>
                            ))}
                        </Table.Tbody>
                    </Table>
                </Table.ScrollContainer>
            )}
            {data.totalPages > 1 && (
                <Group justify="space-between" wrap="wrap">
                    <Text size="sm" c="dimmed">
                        {t('trades.pageInfo', { page: page + 1, pages: data.totalPages, count: data.totalItems })}
                    </Text>
                    <Pagination value={page + 1} onChange={p => setPage(p - 1)} total={data.totalPages} size="sm" />
                </Group>
            )}
        </Stack>
    );
}
