import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
    Anchor,
    Box,
    Button,
    Card,
    Divider,
    Group,
    Modal,
    Paper,
    SimpleGrid,
    Stack,
    Switch,
    Table,
    Text,
    Title,
    Tooltip,
} from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { notifications } from '@mantine/notifications';
import { IconPlus, IconTrendingUp } from '@tabler/icons-react';
import { Trans, useTranslation } from 'react-i18next';
import { instrumentsApi } from '../api/instruments';
import { reportsApi } from '../api/reports';
import { holdingsApi } from '../api/trades';
import { NUMERIC_CELL } from '../components/charts/style';
import { PATHS } from '../components/layout/nav';
import { PortfolioAnalysis } from '../components/analysis/PortfolioAnalysis';
import { DietzNote, InfoTip, PerformanceStrip, ReturnFigure } from '../components/PerformanceStrip';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { TradeForm } from '../components/TradeForm';
import { TradeList } from '../components/TradeList';
import { useData } from '../context/data';
import { useApiError } from '../hooks/useApiError';
import { usePolledLoad, type Polled } from '../hooks/usePolledLoad';
import { QUOTE_REFRESH_MS, useVisiblePolling } from '../hooks/useVisiblePolling';
import type { Holdings, Instrument, Position, Trade } from '../types/investments';
import type { InstrumentPerformance, Performance, PeriodKey } from '../types/reports';
import { gainColor, useFormat, type Formatters } from '../utils/format';
import { headlineReturn } from '../utils/reports';

function Total({ label, note, children }: { label: ReactNode; note?: ReactNode; children: ReactNode }) {
    return (
        <Paper withBorder p="sm" radius="md">
            <Text size="xs" c="dimmed" tt="uppercase" fw={600} component="div">
                {label}
            </Text>
            <Text fw={700} fz="lg" mt={4}>
                {children}
            </Text>
            {note && (
                <Text size="xs" c="dimmed" mt={2} component="div">
                    {note}
                </Text>
            )}
        </Paper>
    );
}

/** A gain: its percentage first when there is one, the amount beside it in smaller type. */
function Gain({ value, pct, fmt }: { value: number | null; pct?: number | null; fmt: Formatters }) {
    if (pct == null) {
        return (
            <Text span inherit c={gainColor(value)}>
                {fmt.signedMoney(value)}
            </Text>
        );
    }
    return (
        <Text span inherit c={gainColor(value)}>
            {fmt.signedPct(pct)}
            <Text span size="sm" fw={500} ml={6}>
                {fmt.signedMoney(value)}
            </Text>
        </Text>
    );
}

/** The sheet's per-position period columns: week, month, year to date. */
const POSITION_PERIODS: readonly PeriodKey[] = ['1W', '1M', 'YTD'];

type PerformanceById = Map<number, InstrumentPerformance>;

function PeriodCell({ perf, period, fmt }: { perf: InstrumentPerformance | undefined; period: PeriodKey; fmt: Formatters }) {
    const entry = perf?.periods[period];
    return (
        <Table.Td ta="right" c={gainColor(headlineReturn(entry).value)} style={NUMERIC_CELL}>
            <ReturnFigure period={entry} />
            <Text size="xs" c={gainColor(entry?.gain)}>
                {fmt.signedMoney(entry?.gain)}
            </Text>
        </Table.Td>
    );
}

function InceptionCell({ perf, fmt }: { perf: InstrumentPerformance | undefined; fmt: Formatters }) {
    const { t } = useTranslation();
    return (
        <Table.Td ta="right" style={NUMERIC_CELL}>
            <Text span size="sm" c={gainColor(perf?.grossGain)}>
                {fmt.signedMoney(perf?.grossGain)}
            </Text>
            <Text size="xs" c="dimmed">
                {t('investments.netShort', { amount: fmt.signedMoney(perf?.netGain) })}
            </Text>
        </Table.Td>
    );
}

function Totals({ holdings, fmt }: { holdings: Holdings; fmt: Formatters }) {
    const { t } = useTranslation();
    const totals = holdings.totals;
    // Value and cost both leave out the positions without a price; say so under the cost, which would otherwise look short.
    const unvaluedNote =
        totals.missingPrices > 0
            ? t('investments.totals.missingPrices', { count: totals.missingPrices, amount: fmt.money(totals.unvaluedCostBasis) })
            : undefined;
    return (
        <SimpleGrid cols={{ base: 2, sm: 3, lg: 4 }} spacing="sm">
            <Total label={t('investments.totals.marketValue')}>{fmt.money(totals.marketValue)}</Total>
            <Total label={t('investments.totals.costBasis')} note={unvaluedNote}>
                {fmt.money(totals.costBasis)}
            </Total>
            <Total label={t('investments.totals.unrealizedGain')}>
                <Gain value={totals.unrealizedGain} pct={totals.unrealizedGainPct} fmt={fmt} />
            </Total>
            <Total label={t('investments.totals.dayChange')}>
                <Gain value={totals.dayChange} fmt={fmt} />
            </Total>
            <Total
                label={<InfoTip label={t('investments.totals.estimatedTax')} help={t('analysis.gains.estimatedTaxHelp')} />}
                note={
                    totals.offsettableLosses > 0 && (
                        <InfoTip
                            label={t('investments.totals.offsettableLosses', { amount: fmt.money(totals.offsettableLosses) })}
                            help={t('analysis.gains.offsettableLossesHelp', { credit: fmt.money(totals.lossTaxCredit) })}
                        />
                    )
                }
            >
                {fmt.money(totals.estimatedTax)}
            </Total>
            <Total label={t('investments.totals.netGain')}>
                <Gain value={totals.netGain} fmt={fmt} />
            </Total>
            <Total label={t('investments.totals.realizedGain')}>
                <Gain value={totals.realizedGain} fmt={fmt} />
            </Total>
        </SimpleGrid>
    );
}

function PositionsTable({
    positions,
    performance,
    showRealized,
    now,
    fmt,
}: {
    positions: Position[];
    performance: PerformanceById;
    showRealized: boolean;
    now: number;
    fmt: Formatters;
}) {
    const { t } = useTranslation();
    return (
        <Table.ScrollContainer minWidth={showRealized ? 1500 : 1380}>
            <Table striped highlightOnHover verticalSpacing="xs">
                <Table.Thead>
                    <Table.Tr>
                        <Table.Th>{t('investments.columns.instrument')}</Table.Th>
                        <Table.Th ta="right">{t('investments.columns.quantity')}</Table.Th>
                        <Table.Th ta="right">{t('investments.columns.avgPrice')}</Table.Th>
                        <Table.Th ta="right">{t('investments.columns.cost')}</Table.Th>
                        <Table.Th ta="right">{t('investments.columns.price')}</Table.Th>
                        <Table.Th ta="right">{t('investments.columns.value')}</Table.Th>
                        <Table.Th ta="right">{t('investments.columns.gain')}</Table.Th>
                        <Table.Th ta="right">{t('investments.columns.today')}</Table.Th>
                        {POSITION_PERIODS.map(period => (
                            <Table.Th key={period} ta="right">
                                {t(`performance.periods.${period}`)}
                            </Table.Th>
                        ))}
                        <Table.Th ta="right">
                            <Group justify="flex-end">
                                <InfoTip label={t('investments.columns.sinceStart')} help={t('investments.sinceStartHelp')} />
                            </Group>
                        </Table.Th>
                        <Table.Th ta="right">{t('investments.columns.weight')}</Table.Th>
                        {showRealized && <Table.Th ta="right">{t('investments.columns.realized')}</Table.Th>}
                    </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                    {positions.map(p => {
                        const foreign = p.quoteCurrency != null && p.quoteCurrency !== 'EUR';
                        return (
                            <Table.Tr key={p.instrumentId} opacity={p.quantity === 0 ? 0.6 : 1}>
                                <Table.Td>
                                    <Text size="sm" fw={500}>
                                        {p.name}
                                    </Text>
                                    <Text size="xs" c="dimmed">
                                        {p.isin}
                                        {p.symbol && ` · ${p.symbol}`}
                                    </Text>
                                </Table.Td>
                                <Table.Td ta="right">{fmt.quantity(p.quantity)}</Table.Td>
                                <Table.Td ta="right">{fmt.price(p.averageCost, 'EUR')}</Table.Td>
                                <Table.Td ta="right">{fmt.money(p.costBasis)}</Table.Td>
                                <Table.Td ta="right">
                                    <Tooltip
                                        label={p.quotedAt ? t('investments.quoteAge', { age: fmt.age(p.quotedAt, now) }) : t('investments.noQuote')}
                                    >
                                        <span>{fmt.price(p.quotePrice, p.quoteCurrency)}</span>
                                    </Tooltip>
                                    {foreign && (
                                        <Text size="xs" c="dimmed">
                                            {fmt.price(p.price, 'EUR')}
                                        </Text>
                                    )}
                                </Table.Td>
                                <Table.Td ta="right">{fmt.money(p.marketValue)}</Table.Td>
                                <Table.Td ta="right" c={gainColor(p.unrealizedGain)}>
                                    {fmt.signedPct(p.unrealizedGainPct)}
                                    <Text size="xs" inherit>
                                        {fmt.signedMoney(p.unrealizedGain)}
                                    </Text>
                                </Table.Td>
                                <Table.Td ta="right" c={gainColor(p.dayChange)}>
                                    {fmt.signedPct(p.dayChangePct)}
                                    <Text size="xs" inherit>
                                        {fmt.signedMoney(p.dayChange)}
                                    </Text>
                                </Table.Td>
                                {POSITION_PERIODS.map(period => (
                                    <PeriodCell key={period} perf={performance.get(p.instrumentId)} period={period} fmt={fmt} />
                                ))}
                                <InceptionCell perf={performance.get(p.instrumentId)} fmt={fmt} />
                                <Table.Td ta="right">{fmt.pct(p.weightPct)}</Table.Td>
                                {showRealized && (
                                    <Table.Td ta="right" c={gainColor(p.realizedGain)}>
                                        {fmt.signedMoney(p.realizedGain)}
                                        {p.realizedTaxes !== 0 && (
                                            <Text size="xs" c="dimmed">
                                                {t('investments.taxes', { amount: fmt.money(p.realizedTaxes) })}
                                            </Text>
                                        )}
                                    </Table.Td>
                                )}
                            </Table.Tr>
                        );
                    })}
                </Table.Tbody>
            </Table>
        </Table.ScrollContainer>
    );
}

/** On a phone: one card per position with the numbers that matter most. */
function PositionCards({
    positions,
    performance,
    showRealized,
    now,
    fmt,
}: {
    positions: Position[];
    performance: PerformanceById;
    showRealized: boolean;
    now: number;
    fmt: Formatters;
}) {
    const { t } = useTranslation();
    return (
        <Card withBorder p={0}>
            {positions.map((p, index) => {
                const perf = performance.get(p.instrumentId);
                return (
                <Box key={p.instrumentId} opacity={p.quantity === 0 ? 0.6 : 1}>
                    {index > 0 && <Divider />}
                    <Stack gap={4} p="sm">
                        <Group justify="space-between" wrap="nowrap" align="flex-start">
                            <Box miw={0}>
                                <Text fw={600} size="sm" lineClamp={2}>
                                    {p.name}
                                </Text>
                                <Text size="xs" c="dimmed">
                                    {fmt.quantity(p.quantity)} × {fmt.price(p.quotePrice, p.quoteCurrency)}
                                    {p.quotedAt && ` · ${fmt.age(p.quotedAt, now)}`}
                                </Text>
                            </Box>
                            <Box ta="right" style={{ flexShrink: 0 }}>
                                <Text fw={700}>{fmt.pct(p.weightPct)}</Text>
                                <Text size="xs" c="dimmed">
                                    {fmt.money(p.marketValue)}
                                </Text>
                            </Box>
                        </Group>
                        <Group justify="space-between" gap="xs">
                            <Text size="xs" c={gainColor(p.unrealizedGain)}>
                                {t('investments.columns.gain')}: {fmt.signedPct(p.unrealizedGainPct)} ({fmt.signedMoney(p.unrealizedGain)})
                            </Text>
                            <Text size="xs" c={gainColor(p.dayChange)}>
                                {t('investments.columns.today')}: {fmt.signedPct(p.dayChangePct)} ({fmt.signedMoney(p.dayChange)})
                            </Text>
                        </Group>
                        {perf && (
                            <Group gap="xs" wrap="wrap">
                                {POSITION_PERIODS.map(period => (
                                    <Text key={period} size="xs" c={gainColor(headlineReturn(perf.periods[period]).value)}>
                                        {t(`performance.periods.${period}`)}: <ReturnFigure period={perf.periods[period]} />
                                    </Text>
                                ))}
                            </Group>
                        )}
                        {perf && (
                            <Text size="xs" c="dimmed">
                                {t('investments.sinceStartLine', {
                                    gross: fmt.signedMoney(perf.grossGain),
                                    net: fmt.signedMoney(perf.netGain),
                                })}
                            </Text>
                        )}
                        {showRealized && p.realizedGain !== 0 && (
                            <Text size="xs" c={gainColor(p.realizedGain)}>
                                {t('investments.columns.realized')}: {fmt.signedMoney(p.realizedGain)}
                            </Text>
                        )}
                    </Stack>
                </Box>
                );
            })}
        </Card>
    );
}

/**
 * Holdings with live values, reloaded every minute while the tab is visible (that is also what makes the backend
 * refresh stale quotes). `version` changes when trades change.
 */
function HoldingsSection({ version, performance }: { version: number; performance: Polled<Performance> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const isMobile = useMediaQuery('(max-width: 48em)');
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

    const performanceById = useMemo<PerformanceById>(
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
            <Totals holdings={holdings} fmt={fmt} />
            {performance.error && <ErrorAlert message={performance.error} onRetry={performance.reload} />}
            {performance.data && performance.data.instruments.length > 0 && (
                <Card withBorder component="section" aria-labelledby="performance-title">
                    <Title order={2} size="h4" id="performance-title" mb="xs">
                        {t('performance.title')}
                    </Title>
                    <PerformanceStrip periods={performance.data.total.periods} />
                    <Text size="xs" c="dimmed" mt="xs">
                        {t('performance.inception', {
                            gross: fmt.signedMoney(performance.data.total.grossGain),
                            net: fmt.signedMoney(performance.data.total.netGain),
                        })}
                    </Text>
                </Card>
            )}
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
            ) : isMobile ? (
                <PositionCards
                    positions={holdings.positions}
                    performance={performanceById}
                    showRealized={includeClosed}
                    now={now}
                    fmt={fmt}
                />
            ) : (
                <PositionsTable
                    positions={holdings.positions}
                    performance={performanceById}
                    showRealized={includeClosed}
                    now={now}
                    fmt={fmt}
                />
            )}
            {holdings.positions.length > 0 && (
                <DietzNote
                    periods={holdings.positions.flatMap(position =>
                        POSITION_PERIODS.map(period => performanceById.get(position.instrumentId)?.periods[period]),
                    )}
                />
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
