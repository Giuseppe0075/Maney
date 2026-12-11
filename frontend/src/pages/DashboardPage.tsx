import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import {
    Alert,
    Anchor,
    Badge,
    Box,
    Card,
    Group,
    Paper,
    SegmentedControl,
    SimpleGrid,
    Stack,
    Table,
    Text,
    Title,
    Tooltip,
} from '@mantine/core';
import { CompositeChart } from '@mantine/charts';
import { IconAlertTriangle, IconChartAreaLine } from '@tabler/icons-react';
import { Trans, useTranslation } from 'react-i18next';
import { reportsApi } from '../api/reports';
import { ChartTooltipCard, SegmentedBar, SeriesKey, type TooltipRow } from '../components/charts/ChartParts';
import {
    allocationColor,
    ALLOCATION_ORDER,
    AREA_FILL_OPACITY,
    CHART_CHROME,
    LINE_CHART_MARGIN,
    moneyAxis,
    NUMERIC_CELL,
    SERIES_COLOR,
    STICKY_CELL,
} from '../components/charts/style';
import { PATHS } from '../components/layout/nav';
import { PerformanceTiles } from '../components/PerformanceStrip';
import { DueCard, PlanningSummary } from '../components/planning/DashboardCards';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useLoad } from '../hooks/useLoad';
import { useMonthAxis } from '../hooks/useMonthAxis';
import { usePolledLoad } from '../hooks/usePolledLoad';
import type { NetWorth, NetWorthMonth, Performance } from '../types/reports';
import { gainColor, useFormat, type Formatters } from '../utils/format';
import { monthsInRange, type HistoryRange } from '../utils/reports';

const DASHBOARD_PERIODS = ['1D', '1M', 'YTD', 'ALL'] as const;

/** A sheet figure further than this from Maney's (in €) is flagged. */
const DIFFERENCE_TOLERANCE = 1;

function Tile({ label, color, children, sub }: { label: string; color?: string; children: ReactNode; sub?: ReactNode }) {
    return (
        <Paper withBorder p="sm" radius="md">
            <Group gap={6} wrap="nowrap">
                {color && <SeriesKey color={color} />}
                <Text size="xs" c="dimmed" fw={600} tt="uppercase">
                    {label}
                </Text>
            </Group>
            <Text fw={700} fz="lg" mt={4}>
                {children}
            </Text>
            {sub && (
                <Text size="xs" c="dimmed" mt={2}>
                    {sub}
                </Text>
            )}
        </Paper>
    );
}

function Headline({ netWorth, now, fmt }: { netWorth: NetWorth; now: number; fmt: Formatters }) {
    const { t } = useTranslation();
    const inv = netWorth.investments;
    return (
        <Stack gap="sm">
            <Card withBorder>
                <Text size="sm" c="dimmed" fw={600}>
                    {t('dashboard.total')}
                </Text>
                <Text fz={{ base: 36, sm: 48 }} fw={700} lh={1.15}>
                    {fmt.money(netWorth.total)}
                </Text>
                <Text size="sm" c="dimmed" mt={4}>
                    {t('dashboard.netOfTax', { amount: fmt.money(netWorth.totalNetOfTax), tax: fmt.money(inv.estimatedTax) })}
                </Text>
                <Text size="xs" c="dimmed" mt="xs">
                    {netWorth.lastQuoteAt
                        ? t('investments.quotesUpdated', { age: fmt.age(netWorth.lastQuoteAt, now) })
                        : t('investments.noQuotes')}
                    {netWorth.refreshing && ` · ${t('investments.refreshing')}`} · {t('investments.delayNote')}
                </Text>
            </Card>
            <SimpleGrid cols={{ base: 2, sm: 3 }} spacing="sm">
                <Tile label={t('dashboard.liquidity')} color={SERIES_COLOR.liquidity}>
                    {fmt.money(netWorth.liquidity.total)}
                </Tile>
                <Tile
                    label={t('dashboard.investments')}
                    color={SERIES_COLOR.investments}
                    sub={
                        <Text span inherit c={gainColor(inv.unrealizedGain)}>
                            {t('dashboard.unrealized', { amount: fmt.signedMoney(inv.unrealizedGain) })}
                        </Text>
                    }
                >
                    {fmt.money(inv.marketValue)}
                </Tile>
                <Tile
                    label={t('dashboard.otherAssets')}
                    sub={
                        <Anchor component={Link} to={PATHS.assets} size="xs">
                            {t('dashboard.otherAssetsLink')}
                        </Anchor>
                    }
                >
                    {fmt.money(netWorth.otherAssets.total)}
                </Tile>
            </SimpleGrid>
            {inv.missingPrices > 0 && (
                <Alert color="yellow" variant="light" icon={<IconAlertTriangle size={18} />}>
                    {t('dashboard.missingPrices', { count: inv.missingPrices })}
                </Alert>
            )}
        </Stack>
    );
}

/** Allocation as a thin segmented bar over a list with names, amounts and shares, in a fixed order. */
function Allocation({ netWorth, fmt }: { netWorth: NetWorth; fmt: Formatters }) {
    const { t } = useTranslation();
    const entries = [...netWorth.allocation].sort(
        (a, b) => ALLOCATION_ORDER.indexOf(a.key) - ALLOCATION_ORDER.indexOf(b.key),
    );
    const name = (key: (typeof entries)[number]['key']) => t(`dashboard.allocation.${key}`);
    const summary = entries.map(e => `${name(e.key)} ${fmt.fraction(e.pct)}`).join(', ');
    return (
        <Card withBorder component="section" aria-labelledby="allocation-title">
            <Title order={2} size="h4" id="allocation-title" mb="sm">
                {t('dashboard.allocation.title')}
            </Title>
            {entries.length === 0 ? (
                <Text size="sm" c="dimmed">
                    {t('dashboard.allocation.empty')}
                </Text>
            ) : (
                <Stack gap="sm">
                    <SegmentedBar
                        label={t('dashboard.allocation.summary', { parts: summary })}
                        parts={entries.map(e => ({ key: e.key, color: allocationColor(e.key), value: e.value }))}
                    />
                    <Table verticalSpacing={4} withRowBorders={false}>
                        <Table.Tbody>
                            {entries.map(e => (
                                <Table.Tr key={e.key}>
                                    <Table.Td px={0}>
                                        <Group gap={8} wrap="nowrap">
                                            <SeriesKey color={allocationColor(e.key)} />
                                            <Text size="sm">{name(e.key)}</Text>
                                        </Group>
                                    </Table.Td>
                                    <Table.Td ta="right" style={NUMERIC_CELL}>
                                        <Text size="sm">{fmt.money(e.value)}</Text>
                                    </Table.Td>
                                    <Table.Td ta="right" px={0} w={70} style={NUMERIC_CELL}>
                                        <Text size="sm" c="dimmed">
                                            {fmt.fraction(e.pct)}
                                        </Text>
                                    </Table.Td>
                                </Table.Tr>
                            ))}
                        </Table.Tbody>
                    </Table>
                    {entries.some(e => e.value < 0) && (
                        <Text size="xs" c="dimmed">
                            {t('dashboard.allocation.negative')}
                        </Text>
                    )}
                </Stack>
            )}
        </Card>
    );
}

function PerformanceCard({
    performance,
    error,
    onRetry,
}: {
    performance: Performance | null;
    error: string | null;
    onRetry: () => void;
}) {
    const { t } = useTranslation();
    return (
        <Card withBorder component="section" aria-labelledby="performance-title">
            <Group justify="space-between" mb="sm">
                <Title order={2} size="h4" id="performance-title">
                    {t('dashboard.performance')}
                </Title>
                <Anchor component={Link} to={PATHS.investments} size="sm">
                    {t('dashboard.performanceDetails')}
                </Anchor>
            </Group>
            {/* After a failed refresh the last figures stay, under the error. */}
            {error && <ErrorAlert message={error} onRetry={onRetry} />}
            {performance ? (
                <PerformanceTiles periods={performance.total.periods} keys={DASHBOARD_PERIODS} />
            ) : (
                !error && <LoadingState />
            )}
        </Card>
    );
}

const estimatedNames = (m: NetWorthMonth) => m.instruments.filter(i => i.estimated).map(i => i.name);

function HistoryChart({ months, fmt }: { months: NetWorthMonth[]; fmt: Formatters }) {
    const { t } = useTranslation();
    const data = months.map(m => ({
        key: m.month,
        label: `${fmt.monthShort(m.month)}${m.partial ? '*' : ''}`,
        liquidity: m.liquidity,
        investments: m.investments,
        invested: m.invested,
    }));
    const byKey = new Map(months.map(m => [m.month, m]));
    const { ref: axisRef, xAxisProps: monthAxis } = useMonthAxis(data.map(d => d.label));
    const series = [
        { name: 'liquidity', label: t('dashboard.liquidity'), color: SERIES_COLOR.liquidity, type: 'area' as const },
        { name: 'investments', label: t('dashboard.investments'), color: SERIES_COLOR.investments, type: 'area' as const },
        { name: 'invested', label: t('dashboard.invested'), color: SERIES_COLOR.invested, type: 'line' as const },
    ];
    return (
        <div ref={axisRef}>
            <CompositeChart
                h={280}
                data={data}
                dataKey="label"
                series={series}
                {...CHART_CHROME}
                curveType="linear"
                withDots={false}
                withLegend
                legendProps={{ verticalAlign: 'top', height: 36 }}
                areaProps={s => (s.type === 'area' ? { stackId: 'net-worth', fillOpacity: AREA_FILL_OPACITY } : {})}
                valueFormatter={value => fmt.compactMoney(value)}
                yAxisProps={moneyAxis(months.flatMap(m => [m.liquidity + m.investments, m.invested, m.liquidity]))}
                xAxisProps={monthAxis}
                composedChartProps={{ margin: LINE_CHART_MARGIN }}
                tooltipAnimationDuration={0}
                tooltipProps={{
                    content: ({ payload }) => {
                        const row = payload?.[0]?.payload as { key: string } | undefined;
                        const month = row ? byKey.get(row.key) : undefined;
                        if (!month) return null;
                        const rows: TooltipRow[] = [
                            { key: 'total', label: t('dashboard.columns.total'), value: fmt.money(month.total), strong: true },
                            { key: 'inv', color: SERIES_COLOR.investments, label: t('dashboard.investments'), value: fmt.money(month.investments) },
                            { key: 'liq', color: SERIES_COLOR.liquidity, label: t('dashboard.liquidity'), value: fmt.money(month.liquidity) },
                            { key: 'cost', color: SERIES_COLOR.invested, kind: 'line', label: t('dashboard.invested'), value: fmt.money(month.invested) },
                            { key: 'gains', label: t('dashboard.columns.gains'), value: fmt.signedMoney(month.gains) },
                        ];
                        const estimated = estimatedNames(month);
                        return (
                            <ChartTooltipCard
                                title={month.partial ? t('dashboard.partialMonth', { month: fmt.month(month.month), date: fmt.date(month.date) }) : fmt.month(month.month)}
                                rows={rows}
                                note={estimated.length > 0 ? t('dashboard.estimatedNote', { names: estimated.join(', ') }) : undefined}
                            />
                        );
                    },
                }}
            />
        </div>
    );
}

function MonthTable({ months, fmt }: { months: NetWorthMonth[]; fmt: Formatters }) {
    const { t } = useTranslation();
    const withReference = months.some(m => m.reference !== null);
    const rows = [...months].reverse();
    return (
        <Table.ScrollContainer minWidth={withReference ? 900 : 700}>
            <Table verticalSpacing={6} highlightOnHover>
                <Table.Thead>
                    <Table.Tr>
                        <Table.Th style={STICKY_CELL}>{t('dashboard.columns.month')}</Table.Th>
                        <Table.Th ta="right">{t('dashboard.liquidity')}</Table.Th>
                        <Table.Th ta="right">{t('dashboard.investments')}</Table.Th>
                        <Table.Th ta="right">{t('dashboard.invested')}</Table.Th>
                        <Table.Th ta="right">{t('dashboard.columns.gains')}</Table.Th>
                        <Table.Th ta="right">{t('dashboard.columns.total')}</Table.Th>
                        {withReference && (
                            <>
                                <Table.Th ta="right">{t('dashboard.columns.sheet')}</Table.Th>
                                <Table.Th ta="right">{t('dashboard.columns.difference')}</Table.Th>
                            </>
                        )}
                    </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                    {rows.map(m => {
                        const estimated = estimatedNames(m);
                        const difference = m.reference ? m.total - m.reference.total : null;
                        const flagged = difference !== null && Math.abs(difference) > DIFFERENCE_TOLERANCE;
                        return (
                            <Table.Tr key={m.month}>
                                <Table.Th scope="row" style={{ ...STICKY_CELL, whiteSpace: 'nowrap' }} fw={500}>
                                    <Group gap={6} wrap="nowrap">
                                        <Text span size="sm" fw={500}>
                                            {fmt.month(m.month)}
                                        </Text>
                                        {m.partial && (
                                            <Tooltip label={t('dashboard.partialHint', { date: fmt.date(m.date) })} withArrow>
                                                <Badge size="xs" variant="light" color="gray">
                                                    {t('dashboard.partial')}
                                                </Badge>
                                            </Tooltip>
                                        )}
                                        {estimated.length > 0 && (
                                            <Tooltip label={t('dashboard.estimatedNote', { names: estimated.join(', ') })} multiline w={260} withArrow>
                                                <Badge size="xs" variant="light" color="yellow">
                                                    {t('dashboard.estimated')}
                                                </Badge>
                                            </Tooltip>
                                        )}
                                    </Group>
                                </Table.Th>
                                <Table.Td ta="right" style={NUMERIC_CELL}>{fmt.money(m.liquidity)}</Table.Td>
                                <Table.Td ta="right" style={NUMERIC_CELL}>{fmt.money(m.investments)}</Table.Td>
                                <Table.Td ta="right" style={NUMERIC_CELL}>{fmt.money(m.invested)}</Table.Td>
                                <Table.Td ta="right" style={NUMERIC_CELL} c={gainColor(m.gains)}>
                                    {fmt.signedMoney(m.gains)}
                                </Table.Td>
                                <Table.Td ta="right" style={NUMERIC_CELL} fw={600}>
                                    {fmt.money(m.total)}
                                </Table.Td>
                                {withReference && (
                                    <>
                                        <Table.Td ta="right" style={NUMERIC_CELL} c="dimmed">
                                            {m.reference ? fmt.money(m.reference.total) : ''}
                                        </Table.Td>
                                        <Table.Td ta="right" style={NUMERIC_CELL} c={flagged ? 'orange' : 'dimmed'} fw={flagged ? 600 : 400}>
                                            {difference === null ? '' : (
                                                <Group gap={4} justify="flex-end" wrap="nowrap">
                                                    {flagged && <IconAlertTriangle size={14} aria-label={t('dashboard.differenceFlag')} />}
                                                    {fmt.signedMoney(difference)}
                                                </Group>
                                            )}
                                        </Table.Td>
                                    </>
                                )}
                            </Table.Tr>
                        );
                    })}
                </Table.Tbody>
            </Table>
        </Table.ScrollContainer>
    );
}

function History({ hasOtherAssets, fmt }: { hasOtherAssets: boolean; fmt: Formatters }) {
    const { t } = useTranslation();
    const { version } = useData();
    const [range, setRange] = useState<HistoryRange>('1Y');
    const loader = useCallback(() => reportsApi.netWorthHistory(), []);
    const history = useLoad(loader);
    const { reload } = history;

    // A quick-add or an import changed the data: the history changes too.
    const seenVersion = useRef(version);
    useEffect(() => {
        if (seenVersion.current === version) return;
        seenVersion.current = version;
        reload();
    }, [version, reload]);

    const months = useMemo(() => monthsInRange(history.data?.months ?? [], range), [history.data, range]);
    const anyEstimated = months.some(m => estimatedNames(m).length > 0);

    return (
        <Card withBorder component="section" aria-labelledby="history-title">
            <Group justify="space-between" mb="sm" wrap="wrap" gap="xs">
                <Title order={2} size="h4" id="history-title">
                    {t('dashboard.history')}
                </Title>
                <SegmentedControl
                    size="xs"
                    value={range}
                    onChange={value => setRange(value as HistoryRange)}
                    aria-label={t('dashboard.range.label')}
                    data={(['1Y', 'YTD', 'ALL'] as const).map(value => ({ value, label: t(`dashboard.range.${value}`) }))}
                />
            </Group>
            {history.error && <ErrorAlert message={history.error} onRetry={reload} />}
            {!history.data ? (
                !history.error && <LoadingState />
            ) : history.data.months.length === 0 ? (
                <Empty title={t('dashboard.noHistory')} icon={<IconChartAreaLine size={32} stroke={1.5} />}>
                    <Text size="sm" c="dimmed" ta="center" maw={420}>
                        <Trans
                            i18nKey="dashboard.noHistoryHint"
                            components={{
                                accounts: <Anchor component={Link} to={PATHS.accounts} />,
                                import: <Anchor component={Link} to={PATHS.import} />,
                            }}
                        />
                    </Text>
                </Empty>
            ) : (
                <Stack gap="sm" style={{ opacity: history.loading ? 0.6 : 1, transition: 'opacity 150ms' }}>
                    <Box>
                        <HistoryChart months={months} fmt={fmt} />
                    </Box>
                    <Stack gap={2}>
                        {months.some(m => m.partial) && (
                            <Text size="xs" c="dimmed">
                                {t('dashboard.partialFootnote')}
                            </Text>
                        )}
                        {anyEstimated && (
                            <Text size="xs" c="dimmed">
                                {t('dashboard.estimatedFootnote')}
                            </Text>
                        )}
                        {hasOtherAssets && (
                            <Text size="xs" c="dimmed">
                                {t('dashboard.otherAssetsNote')}
                            </Text>
                        )}
                    </Stack>
                    <Title order={3} size="h5" mt="sm">
                        {t('dashboard.monthTable')}
                    </Title>
                    <MonthTable months={months} fmt={fmt} />
                </Stack>
            )}
        </Card>
    );
}

/**
 * The landing page: today's net worth and its split, a few performance figures (both polled every 60 s while the tab
 * is visible, like Investments) and the month-end history next to the sheet's own figures.
 */
export function DashboardPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { version } = useData();
    const netWorthLoader = useCallback(() => reportsApi.netWorth(), []);
    const performanceLoader = useCallback(() => reportsApi.performance(), []);
    const netWorth = usePolledLoad(netWorthLoader, version);
    const performance = usePolledLoad(performanceLoader, version);

    return (
        <>
            <PageHeader title={t('nav.dashboard')} />
            <DueCard />
            {!netWorth.data ? (
                netWorth.error ? (
                    <ErrorAlert message={netWorth.error} onRetry={netWorth.reload} />
                ) : (
                    <LoadingState />
                )
            ) : (
                <Stack gap="md">
                    {netWorth.error && <ErrorAlert message={netWorth.error} onRetry={netWorth.reload} />}
                    <Headline netWorth={netWorth.data} now={netWorth.now} fmt={fmt} />
                    <SimpleGrid cols={{ base: 1, md: 2 }} spacing="md">
                        <Allocation netWorth={netWorth.data} fmt={fmt} />
                        <PerformanceCard performance={performance.data} error={performance.error} onRetry={performance.reload} />
                    </SimpleGrid>
                    <PlanningSummary />
                    <History hasOtherAssets={netWorth.data.otherAssets.items.length > 0} fmt={fmt} />
                </Stack>
            )}
        </>
    );
}
