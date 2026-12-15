import { useCallback, useMemo, useState, type ReactNode } from 'react';
import {
    Badge,
    Box,
    Button,
    Divider,
    Grid,
    Group,
    Modal,
    SegmentedControl,
    SimpleGrid,
    Stack,
    Table,
    Text,
    Title,
} from '@mantine/core';
import { AreaChart, DonutChart } from '@mantine/charts';
import { useMediaQuery } from '@mantine/hooks';
import { IconChartAreaLine } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { reportsApi } from '../../api/reports';
import { useLoad, type Loaded } from '../../hooks/useLoad';
import { useElementWidth } from '../../hooks/useMonthAxis';
import type { Polled } from '../../hooks/usePolledLoad';
import {
    EXPOSURE_DIMENSIONS,
    PORTFOLIO_RANGES,
    type ExposureDimension,
    type ExposureReport,
    type PortfolioHistory,
    type PortfolioRange,
} from '../../types/analysis';
import type { Performance } from '../../types/reports';
import { breakdownRows, gainBreakdown, historyTicks, unclassifiedInstruments, type BreakdownRow } from '../../utils/analysis';
import { gainColor, monthOf, useFormat, type Formatters } from '../../utils/format';
import { ChartTooltipCard, SeriesKey } from '../charts/ChartParts';
import { AREA_FILL_OPACITY, CHART_CHROME, fittedMoneyAxis, LINE_CHART_MARGIN, NUMERIC_CELL, SERIES_COLOR } from '../charts/style';
import { InfoTip } from '../PerformanceStrip';
import { ChartArea, SectionCard } from '../SectionCard';
import { Empty, ErrorAlert, LoadingState } from '../states';
import { ExposureEditor, type ExposureEditorInstrument } from './ExposureEditor';
import { sliceColor, sliceLabel } from './labels';

/** Points valued at a trade's price instead of a close: the same yellow as the "stimato" badges. */
const ESTIMATED_COLOR = 'var(--mantine-color-yellow-6)';
/** Room one x-axis label needs ("11 dic", "gen 26") plus a gap, and the y axis's width, in px. */
const TICK_WIDTH = 56;
const Y_AXIS_WIDTH = 72;
/** The value chart's height on its own; in a dashboard grid cell it takes the widget's height. */
const CHART_HEIGHT = 260;

function ValueChart({ history, height, fmt }: { history: PortfolioHistory; height: number; fmt: Formatters }) {
    const { t } = useTranslation();
    const { ref, width } = useElementWidth();
    const points = history.points;
    const byDate = useMemo(() => new Map(points.map(p => [p.date, p])), [points]);
    const data = points.map(p => ({
        date: p.date,
        value: p.value,
        invested: p.invested,
        estimated: p.estimated ? p.value : null,
    }));
    const maxTicks = Math.max(2, Math.floor(((width || 320) - Y_AXIS_WIDTH) / TICK_WIDTH));
    const { ticks, unit } = historyTicks(
        points.map(p => p.date),
        maxTicks,
    );
    const last = points[points.length - 1];
    return (
        <Box
            ref={ref}
            role="img"
            aria-label={t('analysis.value.summary', { value: fmt.money(last.value), invested: fmt.money(last.invested), date: fmt.date(last.date) })}
        >
            <AreaChart
                h={height}
                data={data}
                dataKey="date"
                series={[
                    { name: 'value', label: t('analysis.value.value'), color: SERIES_COLOR.investments },
                    { name: 'invested', label: t('analysis.value.invested'), color: SERIES_COLOR.invested },
                    { name: 'estimated', label: t('analysis.value.estimated'), color: ESTIMATED_COLOR },
                ]}
                {...CHART_CHROME}
                curveType="linear"
                withDots={false}
                fillOpacity={AREA_FILL_OPACITY}
                connectNulls={false}
                // Invested is a line over the value's wash; "estimated" only draws its dots on the value line.
                areaProps={series =>
                    series.name === 'invested'
                        ? { fill: 'none' }
                        : series.name === 'estimated'
                          ? {
                                fill: 'none',
                                stroke: 'none',
                                dot: { r: 3, fill: ESTIMATED_COLOR, stroke: 'var(--mantine-color-body)', strokeWidth: 1 },
                            }
                          : {}
                }
                valueFormatter={value => fmt.compactMoney(value)}
                // Scaled to the value's lowest and highest amounts in the range rather than from zero, so its changes
                // are visible. The invested line may fall outside: it is clipped there (the tooltip still shows it).
                yAxisProps={{ ...fittedMoneyAxis(points.map(p => p.value)), allowDataOverflow: true }}
                xAxisProps={{
                    ticks,
                    interval: 0,
                    tickFormatter: (date: string) => (unit === 'month' ? fmt.monthShort(monthOf(date)) : fmt.dayShort(date)),
                }}
                areaChartProps={{ margin: LINE_CHART_MARGIN }}
                tooltipAnimationDuration={0}
                tooltipProps={{
                    content: ({ payload }) => {
                        const row = payload?.[0]?.payload as { date: string } | undefined;
                        const point = row ? byDate.get(row.date) : undefined;
                        if (!point) return null;
                        return (
                            <ChartTooltipCard
                                title={fmt.date(point.date)}
                                rows={[
                                    { key: 'value', color: SERIES_COLOR.investments, label: t('analysis.value.value'), value: fmt.money(point.value) },
                                    {
                                        key: 'invested',
                                        color: SERIES_COLOR.invested,
                                        kind: 'line',
                                        label: t('analysis.value.invested'),
                                        value: fmt.money(point.invested),
                                    },
                                    { key: 'gain', label: t('analysis.value.gain'), value: fmt.signedMoney(point.value - point.invested), strong: true },
                                ]}
                                note={point.estimated ? t('analysis.value.estimatedNote') : undefined}
                            />
                        );
                    },
                }}
            />
        </Box>
    );
}

/** Market value against the money invested, day by day, over a chosen range. */
export function ValueOverTime({ version, quotesAt }: { version: number; quotesAt: number }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [range, setRange] = useState<PortfolioRange>('1Y');
    const loader = useCallback(() => {
        void version; // trades changed: load again
        void quotesAt; // the polled performance arrived, with fresh quotes: today's point moves too
        return reportsApi.portfolioHistory(range).then(data => ({ range, data }));
    }, [range, version, quotesAt]);
    const loaded = useLoad(loader);
    // Dimmed only while another range loads, not on the background reload of each quote poll.
    const history = {
        ...loaded,
        data: loaded.data?.data ?? null,
        loading: loaded.loading && loaded.data?.range !== range,
    };
    const points = history.data?.points ?? [];
    const anyEstimated = points.some(p => p.estimated);

    return (
        <SectionCard
            title={t('analysis.value.title')}
            titleOrder={3}
            h="100%"
            actions={
                <SegmentedControl
                    size="xs"
                    value={range}
                    onChange={value => setRange(value as PortfolioRange)}
                    aria-label={t('analysis.value.rangeLabel')}
                    data={PORTFOLIO_RANGES.map(value => ({ value, label: t(`analysis.ranges.${value}`) }))}
                />
            }
        >
            {history.error && <ErrorAlert message={history.error} onRetry={history.reload} />}
            {!history.data ? (
                !history.error && <LoadingState />
            ) : points.length === 0 ? (
                <Empty title={t('analysis.value.empty')} description={t('analysis.value.emptyHint')} icon={<IconChartAreaLine size={32} stroke={1.5} />} />
            ) : (
                <Stack gap="xs" style={{ flex: 1, minHeight: 0, opacity: history.loading ? 0.6 : 1, transition: 'opacity 150ms' }}>
                    <Group gap="md" wrap="wrap">
                        <Group gap={6} wrap="nowrap">
                            <SeriesKey color={SERIES_COLOR.investments} />
                            <Text size="xs">{t('analysis.value.value')}</Text>
                        </Group>
                        <Group gap={6} wrap="nowrap">
                            <SeriesKey color={SERIES_COLOR.invested} kind="line" />
                            <Text size="xs">{t('analysis.value.invested')}</Text>
                        </Group>
                        {anyEstimated && (
                            <Group gap={6} wrap="nowrap">
                                <Box component="span" aria-hidden w={8} h={8} bg={ESTIMATED_COLOR} style={{ display: 'inline-block', borderRadius: '50%' }} />
                                <Text size="xs">{t('analysis.value.estimated')}</Text>
                            </Group>
                        )}
                    </Group>
                    <ChartArea height={CHART_HEIGHT}>
                        {height => history.data && <ValueChart history={history.data} height={height} fmt={fmt} />}
                    </ChartArea>
                    {anyEstimated && (
                        <Text size="xs" c="dimmed">
                            {t('analysis.value.estimatedFootnote')}
                        </Text>
                    )}
                    {history.data.interval === 'WEEK' && (
                        <Text size="xs" c="dimmed">
                            {t('analysis.value.weekly')}
                        </Text>
                    )}
                </Stack>
            )}
        </SectionCard>
    );
}

function GainLine({ label, children, strong, sub }: { label: ReactNode; children: ReactNode; strong?: boolean; sub?: boolean }) {
    return (
        <Group justify="space-between" wrap="nowrap" gap="sm" pl={sub ? 'md' : 0}>
            <Text size="sm" c={sub ? 'dimmed' : undefined} fw={strong ? 600 : undefined} component="div">
                {label}
            </Text>
            <Text size="sm" fw={strong ? 700 : 500} c={sub ? 'dimmed' : undefined} style={NUMERIC_CELL} component="div">
                {children}
            </Text>
        </Group>
    );
}

/** Since the first trade: unrealized + realized = gross (fees already inside), minus taxes paid and estimated = net. */
export function GainBreakdownCard({ performance }: { performance: Polled<Performance> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const negative = (value: number | null) => (value == null ? null : -value);
    const signed = (value: number | null) => (
        <Text span inherit c={gainColor(value)}>
            {fmt.signedMoney(value)}
        </Text>
    );
    const figures = performance.data ? gainBreakdown(performance.data.total) : null;
    return (
        <SectionCard
            title={t('analysis.gains.title')}
            titleOrder={3}
            h="100%"
            subtitle={
                <Text size="xs" c="dimmed">
                    {t('analysis.gains.subtitle')}
                </Text>
            }
        >
            {performance.error && <ErrorAlert message={performance.error} onRetry={performance.reload} />}
            {!figures ? (
                !performance.error && <LoadingState />
            ) : (
                <Stack gap={6}>
                    <GainLine label={t('analysis.gains.unrealized')}>{signed(figures.unrealized)}</GainLine>
                    <GainLine label={t('analysis.gains.realized')}>{signed(figures.realized)}</GainLine>
                    <Divider />
                    <GainLine label={t('analysis.gains.gross')} strong>
                        {signed(figures.gross)}
                    </GainLine>
                    <GainLine label={<InfoTip label={t('analysis.gains.fees')} help={t('analysis.gains.feesHelp')} />} sub>
                        {fmt.money(figures.fees)}
                    </GainLine>
                    <GainLine label={t('analysis.gains.taxesPaid')}>{fmt.signedMoney(negative(figures.taxesPaid))}</GainLine>
                    <GainLine label={<InfoTip label={t('analysis.gains.estimatedTax')} help={t('analysis.gains.estimatedTaxHelp')} />}>
                        {fmt.signedMoney(negative(figures.estimatedTax))}
                    </GainLine>
                    <Divider />
                    <GainLine label={t('analysis.gains.net')} strong>
                        {signed(figures.net)}
                    </GainLine>
                </Stack>
            )}
        </SectionCard>
    );
}

function BreakdownTable({
    rows,
    dimension,
    total,
    fmt,
}: {
    rows: BreakdownRow[];
    dimension: ExposureDimension;
    total: number;
    fmt: Formatters;
}) {
    const { t } = useTranslation();
    const help = (row: BreakdownRow) =>
        row.kind === 'other' ? t('analysis.breakdown.otherHelp') : row.kind === 'unclassified' ? t('analysis.breakdown.unclassifiedHelp') : null;
    return (
        <Table verticalSpacing={4} withRowBorders={false}>
            <Table.Thead>
                <Table.Tr>
                    <Table.Th px={0}>{t('analysis.breakdown.columns.name')}</Table.Th>
                    <Table.Th ta="right" w={64}>
                        {t('analysis.breakdown.columns.weight')}
                    </Table.Th>
                    <Table.Th ta="right" px={0}>
                        {t('analysis.breakdown.columns.value')}
                    </Table.Th>
                </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
                {rows.map(row => {
                    const greyed = row.kind !== 'slice';
                    const label = sliceLabel(t, fmt.locale, dimension, row.key);
                    const rowHelp = help(row);
                    return (
                        <Table.Tr key={row.key}>
                            <Table.Td px={0}>
                                <Group gap={8} wrap="nowrap">
                                    <SeriesKey color={sliceColor(row)} />
                                    <Text size="sm" c={greyed ? 'dimmed' : undefined} component="div">
                                        {rowHelp ? <InfoTip label={label} help={rowHelp} /> : label}
                                    </Text>
                                </Group>
                            </Table.Td>
                            <Table.Td ta="right" style={NUMERIC_CELL}>
                                <Text size="sm" fw={greyed ? undefined : 600} c={greyed ? 'dimmed' : undefined}>
                                    {fmt.fraction(row.weight)}
                                </Text>
                            </Table.Td>
                            <Table.Td ta="right" px={0} style={NUMERIC_CELL}>
                                <Text size="sm" c="dimmed">
                                    {fmt.money(row.value)}
                                </Text>
                            </Table.Td>
                        </Table.Tr>
                    );
                })}
            </Table.Tbody>
            <Table.Tfoot>
                <Table.Tr>
                    <Table.Th px={0}>{t('analysis.breakdown.totalLabel')}</Table.Th>
                    <Table.Th />
                    <Table.Th ta="right" px={0} style={NUMERIC_CELL}>
                        {fmt.money(total)}
                    </Table.Th>
                </Table.Tr>
            </Table.Tfoot>
        </Table>
    );
}

function BreakdownDonut({ rows, dimension, total, fmt }: { rows: BreakdownRow[]; dimension: ExposureDimension; total: number; fmt: Formatters }) {
    const { t } = useTranslation();
    const labelled = rows.map(row => ({ row, label: sliceLabel(t, fmt.locale, dimension, row.key) }));
    const byLabel = new Map(labelled.map(entry => [entry.label, entry.row]));
    const summary = labelled.map(({ row, label }) => `${label} ${fmt.fraction(row.weight)}`).join(', ');
    return (
        <Box role="img" aria-label={t('analysis.breakdown.summary', { parts: summary })}>
            <DonutChart
                mx="auto"
                size={180}
                thickness={26}
                paddingAngle={1}
                data={labelled.map(({ row, label }) => ({ name: label, value: row.value, color: sliceColor(row) }))}
                chartLabel={fmt.compactMoney(total)}
                tooltipDataSource="segment"
                tooltipAnimationDuration={0}
                tooltipProps={{
                    content: ({ payload }) => {
                        const name = payload?.[0]?.name as string | undefined;
                        const row = name ? byLabel.get(name) : undefined;
                        if (!name || !row) return null;
                        return (
                            <ChartTooltipCard
                                title={name}
                                rows={[
                                    { key: 'value', color: sliceColor(row), label: t('analysis.breakdown.columns.value'), value: fmt.money(row.value) },
                                    { key: 'weight', label: t('analysis.breakdown.columns.weight'), value: fmt.fraction(row.weight) },
                                ]}
                            />
                        );
                    },
                }}
            />
        </Box>
    );
}

/**
 * Where the money is, for one dimension: donut and table, and the positions left out for lack of a price. Investments
 * passes the dimension control as `actions` and the "to classify" list as `children`; the dashboard widget fixes the
 * dimension in its settings and links to Investments.
 */
export function Breakdowns({
    exposure,
    dimension,
    title,
    actions,
    link,
    children,
}: {
    /** Null until the shared report is requested. */
    exposure: Loaded<ExposureReport> | null;
    dimension: ExposureDimension;
    title?: string;
    actions?: ReactNode;
    link?: { to: string; label: string };
    children?: (data: ExposureReport) => ReactNode;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const data = exposure?.data ?? null;
    const error = exposure?.error ?? null;
    const rows = breakdownRows(data?.dimensions[dimension]);
    const noPrice = data ? data.instruments.filter(i => i.value == null) : [];

    return (
        <SectionCard title={title ?? t('analysis.breakdown.title')} titleOrder={3} actions={actions} link={link}>
            {error && exposure && <ErrorAlert message={error} onRetry={exposure.reload} />}
            {!data ? (
                !error && <LoadingState />
            ) : (
                <Stack gap="md">
                    {rows.length === 0 ? (
                        <Text size="sm" c="dimmed">
                            {t('analysis.breakdown.empty')}
                        </Text>
                    ) : (
                        // Container query: the dashboard widget can be narrow on a wide screen.
                        <SimpleGrid type="container" cols={{ base: 1, '480px': 2 }} spacing="lg">
                            <BreakdownDonut rows={rows} dimension={dimension} total={data.total} fmt={fmt} />
                            <Box>
                                <BreakdownTable rows={rows} dimension={dimension} total={data.total} fmt={fmt} />
                                {dimension === 'CURRENCY' && (
                                    <Text size="xs" c="dimmed" mt="xs">
                                        {t('analysis.breakdown.currencyNote')}
                                    </Text>
                                )}
                            </Box>
                        </SimpleGrid>
                    )}
                    {children?.(data)}
                    {noPrice.length > 0 && (
                        <Group gap={6} wrap="wrap">
                            <Badge size="xs" variant="light" color="yellow">
                                {t('analysis.breakdown.noPrice')}
                            </Badge>
                            <Text size="xs" c="dimmed">
                                {t('analysis.breakdown.noPriceNote', { names: noPrice.map(i => i.name).join(', ') })}
                            </Text>
                        </Group>
                    )}
                </Stack>
            )}
        </SectionCard>
    );
}

/** The positions without weights for a dimension, each with a button that opens the exposure editor. */
function ToClassify({
    data,
    dimension,
    onEdit,
}: {
    data: ExposureReport;
    dimension: ExposureDimension;
    onEdit: (instrument: ExposureEditorInstrument) => void;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    if (data.instruments.length === 0) return null;
    const toClassify = unclassifiedInstruments(data.instruments, dimension);
    return (
        <Stack gap={6}>
            <Title order={4} size="h5">
                {t('analysis.breakdown.toClassify')}
            </Title>
            {toClassify.length === 0 ? (
                <Text size="sm" c="dimmed">
                    {t('analysis.breakdown.allClassified')}
                </Text>
            ) : (
                <>
                    <Text size="xs" c="dimmed">
                        {t('analysis.breakdown.toClassifyHint')}
                    </Text>
                    {toClassify.map(i => (
                        <Group key={i.instrumentId} justify="space-between" wrap="nowrap" gap="sm">
                            <Box miw={0}>
                                <Text size="sm" fw={500} lineClamp={2}>
                                    {i.name}
                                </Text>
                                <Text size="xs" c="dimmed">
                                    {i.isin} · {i.value == null ? t('analysis.breakdown.noPrice') : fmt.money(i.value)}
                                </Text>
                            </Box>
                            <Button
                                size="compact-sm"
                                variant="light"
                                style={{ flexShrink: 0 }}
                                onClick={() => onEdit({ id: i.instrumentId, name: i.name, assetClass: i.assetClass })}
                            >
                                {t('analysis.breakdown.setWeights')}
                            </Button>
                        </Group>
                    ))}
                </>
            )}
        </Stack>
    );
}

/** Investments' breakdowns: the dimension picker, and the positions to classify with the exposure editor. */
function ClassifiableBreakdowns({ version, quotesAt }: { version: number; quotesAt: number }) {
    const { t } = useTranslation();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const [dimension, setDimension] = useState<ExposureDimension>('COUNTRY');
    const [editing, setEditing] = useState<ExposureEditorInstrument | null>(null);
    const loader = useCallback(() => {
        void version; // trades changed: load again
        void quotesAt; // the polled performance arrived, with fresh quotes
        return reportsApi.exposure();
    }, [version, quotesAt]);
    const report = useLoad<ExposureReport>(loader);

    return (
        <>
            <Breakdowns
                exposure={report}
                dimension={dimension}
                actions={
                    <SegmentedControl
                        size="xs"
                        value={dimension}
                        onChange={value => setDimension(value as ExposureDimension)}
                        aria-label={t('analysis.breakdown.dimensionLabel')}
                        data={EXPOSURE_DIMENSIONS.map(value => ({ value, label: t(`analysis.breakdown.dimensions.${value}`) }))}
                    />
                }
            >
                {data => <ToClassify data={data} dimension={dimension} onEdit={setEditing} />}
            </Breakdowns>
            <Modal
                opened={editing !== null}
                onClose={() => setEditing(null)}
                title={t('exposure.title', { name: editing?.name ?? '' })}
                size="xl"
                fullScreen={isMobile}
                radius={isMobile ? 0 : 'md'}
            >
                {editing !== null && (
                    <ExposureEditor
                        key={editing.id}
                        instrument={editing}
                        onSaved={() => {
                            setEditing(null);
                            report.reload();
                        }}
                        onChanged={report.reload}
                        onCancel={() => setEditing(null)}
                    />
                )}
            </Modal>
        </>
    );
}

/**
 * The "Analisi" section of the Investments page: value over time, the gain breakdown and the breakdowns by country,
 * region, sector and currency. `version` changes when trades change.
 */
/**
 * The breakdowns and the history carry today's quotes too: they reload whenever the page's polled performance
 * arrives (every 60 s while visible), so they never show other values than the holdings above them.
 */
export function PortfolioAnalysis({ performance, version }: { performance: Polled<Performance>; version: number }) {
    const { t } = useTranslation();
    return (
        <Box component="section" aria-labelledby="analysis-title" mt="xl">
            <Title order={2} size="h3" id="analysis-title" mb="sm">
                {t('analysis.title')}
            </Title>
            <Stack gap="md">
                <Grid gap="md">
                    <Grid.Col span={{ base: 12, lg: 8 }}>
                        <ValueOverTime version={version} quotesAt={performance.now} />
                    </Grid.Col>
                    <Grid.Col span={{ base: 12, lg: 4 }}>
                        <GainBreakdownCard performance={performance} />
                    </Grid.Col>
                </Grid>
                <ClassifiableBreakdowns version={version} quotesAt={performance.now} />
            </Stack>
        </Box>
    );
}
