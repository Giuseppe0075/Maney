import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
    Anchor,
    Box,
    Button,
    Group,
    Modal,
    Stack,
    Switch,
    Text,
    Title,
} from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconPlus, IconTrendingUp } from '@tabler/icons-react';
import { Trans, useTranslation } from 'react-i18next';
import { instrumentsApi } from '../api/instruments';
import { reportsApi } from '../api/reports';
import { holdingsApi } from '../api/trades';
import { PATHS } from '../components/layout/nav';
import { PortfolioAnalysis, ValueOverTime } from '../components/analysis/PortfolioAnalysis';
import { PositionList } from '../components/PositionList';
import { SectionTabs } from '../components/layout/SectionTabs';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { TradeForm } from '../components/TradeForm';
import { TradeList } from '../components/TradeList';
import { useData } from '../context/data';
import { useApiError } from '../hooks/useApiError';
import { usePolledLoad, type Polled } from '../hooks/usePolledLoad';
import { QUOTE_REFRESH_MS, useVisiblePolling } from '../hooks/useVisiblePolling';
import type { Holdings, Instrument, Trade } from '../types/investments';
import type { InstrumentPerformance, Performance } from '../types/reports';
import { useFormat } from '../utils/format';

/**
 * Holdings with live values, reloaded every minute while the tab is visible (that is also what makes the backend
 * refresh stale quotes). `version` changes when trades change.
 */
function HoldingsSection({ version, performance }: { version: number; performance: Polled<Performance> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [holdings, setHoldings] = useState<Holdings | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [includeClosed, setIncludeClosed] = useState(false);
    const [now, setNow] = useState(() => Date.now());
    const requestSeq = useRef(0);
    const onApiError = useApiError();

    const loadHoldings = useCallback(async () => {
        const seq = ++requestSeq.current;
        try {
            const result = await holdingsApi.get(includeClosed);
            if (seq !== requestSeq.current) return; // a newer request is in flight
            setHoldings(result);
            setError(null);
        } catch (err) {
            const message = onApiError(err);
            if (seq === requestSeq.current && message) setError(message);
        } finally {
            if (seq === requestSeq.current) setNow(Date.now());
        }
    }, [includeClosed, onApiError]);

    useVisiblePolling(loadHoldings, QUOTE_REFRESH_MS);

    const performanceById = useMemo<ReadonlyMap<number, InstrumentPerformance>>(
        () => new Map((performance.data?.instruments ?? []).map(i => [i.instrumentId, i])),
        [performance.data],
    );

    // Trades changed: reload now (the polling keeps its rhythm).
    const seenVersion = useRef(version);
    useEffect(() => {
        if (seenVersion.current === version) return;
        seenVersion.current = version;
        void loadHoldings();
    }, [version, loadHoldings]);

    if (!holdings) return error ? <ErrorAlert message={error} onRetry={() => void loadHoldings()} /> : <LoadingState />;

    return (
        <Stack gap="md">
            {error && <ErrorAlert message={error} />}
            <Text size="sm" c="dimmed">
                {holdings.lastQuoteAt
                    ? t('investments.quotesUpdated', { age: fmt.age(holdings.lastQuoteAt, now) })
                    : t('investments.noQuotes')}
                {holdings.refreshing && ` · ${t('investments.refreshing')}`} · {t('investments.delayNote')}
            </Text>
            {holdings.totals.missingPrices > 0 && (
                <Text size="sm" c="dimmed">
                    {t('investments.missingPrices', {
                        count: holdings.totals.missingPrices,
                        amount: fmt.money(holdings.totals.unvaluedCostBasis),
                    })}
                </Text>
            )}
            {performance.error && <ErrorAlert message={performance.error} onRetry={performance.reload} />}
            <Switch
                label={t('investments.showClosed')}
                checked={includeClosed}
                onChange={e => setIncludeClosed(e.currentTarget.checked)}
            />
            {holdings.positions.length === 0 ? (
                <Empty title={t('investments.noPositions')} icon={<IconTrendingUp size={32} stroke={1.5} />}>
                    <Text size="sm" c="dimmed" ta="center" maw={420}>
                        <Trans
                            i18nKey="investments.noPositionsHint"
                            components={{
                                instruments: <Anchor component={Link} to={PATHS.instruments} />,
                                import: <Anchor component={Link} to={PATHS.import} />,
                            }}
                        />
                    </Text>
                </Empty>
            ) : (
                <PositionList positions={holdings.positions} performance={performanceById} now={now} />
            )}
        </Stack>
    );
}

/** Holdings plus the trades that make them up. */
export function InvestmentsPage() {
    const { t } = useTranslation();
    const { accounts, changed } = useData();
    const [instruments, setInstruments] = useState<Instrument[] | null>(null);
    const [refError, setRefError] = useState<string | null>(null);
    /** null: form closed; 'new': new trade; otherwise the trade being edited. */
    const [editing, setEditing] = useState<Trade | 'new' | null>(null);
    const [tradesVersion, setTradesVersion] = useState(0);
    const onApiError = useApiError();
    const [params] = useSearchParams();
    const linkedTrade = Number(params.get('trade')) || null;
    // Polled here: the holdings and the analysis's gain breakdown both show it.
    const performanceLoader = useCallback(() => reportsApi.performance(), []);
    const performance = usePolledLoad(performanceLoader, tradesVersion);

    useEffect(() => {
        instrumentsApi
            .list()
            .then(setInstruments)
            .catch(err => {
                const message = onApiError(err);
                if (message) setRefError(message);
            });
    }, [onApiError]);

    const tradesChanged = () => {
        setTradesVersion(v => v + 1);
        changed(); // cash balances and the transaction list change too
    };

    const onSaved = (trade: Trade) => {
        notifications.show({
            message: `${editing === 'new' ? t('trades.saved') : t('trades.updated')}: ${t(`kinds.${trade.side}`)}`,
            color: 'teal',
        });
        setEditing(null);
        tradesChanged();
    };

    return (
        <>
            <PageHeader title={t('investments.title')}>
                <Button variant="default" component={Link} to={PATHS.instruments}>
                    {t('nav.instruments')}
                </Button>
            </PageHeader>
            <SectionTabs section="investments" />
            <Box mb="md">
                <ValueOverTime version={tradesVersion} quotesAt={performance.now} />
            </Box>
            <HoldingsSection version={tradesVersion} performance={performance} />
            <PortfolioAnalysis performance={performance} version={tradesVersion} />

            <Group justify="space-between" mt="xl" mb="sm">
                <Title order={2} size="h3" id="trades">
                    {t('investments.trades.title')}
                </Title>
                <Button
                    leftSection={<IconPlus size={18} />}
                    onClick={() => setEditing('new')}
                    disabled={!instruments || instruments.length === 0}
                >
                    {t('investments.trades.add')}
                </Button>
            </Group>
            {refError && <ErrorAlert message={refError} />}
            {instruments?.length === 0 && (
                <Text size="sm" c="dimmed" mb="sm">
                    <Trans i18nKey="investments.trades.needInstrument" components={{ link: <Anchor component={Link} to={PATHS.instruments} /> }} />
                </Text>
            )}
            <TradeList
                instruments={instruments ?? []}
                accounts={accounts ?? []}
                version={tradesVersion}
                onEdit={setEditing}
                onChanged={tradesChanged}
                highlightId={linkedTrade}
            />
            <Modal
                opened={editing !== null}
                onClose={() => setEditing(null)}
                title={editing === 'new' ? t('investments.trades.add') : t('investments.trades.edit')}
                size="lg"
            >
                {editing !== null && (
                    <TradeForm
                        key={editing === 'new' ? 'new' : editing.id}
                        instruments={instruments ?? []}
                        accounts={accounts ?? []}
                        trade={editing === 'new' ? undefined : editing}
                        onSaved={onSaved}
                        onCancel={() => setEditing(null)}
                    />
                )}
            </Modal>
        </>
    );
}
