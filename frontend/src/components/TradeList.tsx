import { useEffect, useState } from 'react';
import { ActionIcon, Badge, Group, Pagination, Stack, Table, Text, Tooltip, VisuallyHidden } from '@mantine/core';
import { modals } from '@mantine/modals';
import { IconPencil, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { tradesApi } from '../api/trades';
import { useApiError } from '../hooks/useApiError';
import type { Account, PageResponse } from '../types/ledger';
import type { Instrument, Trade } from '../types/investments';
import { useFormat } from '../utils/format';
import { Empty, ErrorAlert, LoadingState } from './states';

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
                                <Table.Tr key={trade.id}>
                                    <Table.Td>{fmt.date(trade.date)}</Table.Td>
                                    <Table.Td>
                                        <Badge variant="light" color={trade.side === 'BUY' ? 'blue' : 'grape'} miw="max-content">
                                            {t(`kinds.${trade.side}`)}
                                        </Badge>
                                    </Table.Td>
                                    <Table.Td>{instrumentName(trade.instrumentId)}</Table.Td>
                                    <Table.Td ta="right">{fmt.quantity(trade.quantity)}</Table.Td>
                                    <Table.Td ta="right">{fmt.money(trade.amount)}</Table.Td>
                                    <Table.Td ta="right">{fmt.price(trade.unitPrice, 'EUR')}</Table.Td>
                                    <Table.Td ta="right">{fmt.money(trade.fees)}</Table.Td>
                                    <Table.Td ta="right">{fmt.money(trade.taxes)}</Table.Td>
                                    <Table.Td ta="right" c={trade.side === 'BUY' ? 'red' : 'teal'}>
                                        {fmt.signedMoney(trade.side === 'BUY' ? -trade.cashAmount : trade.cashAmount)}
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
