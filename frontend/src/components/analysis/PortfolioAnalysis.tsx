import { memo, useCallback, useEffect, useState, type MouseEvent as ReactMouseEvent, type ReactNode } from 'react';
import {
    Badge,
    Box,
    Button,
    Center,
    CloseButton,
    Divider,
    Group,
    Modal,
    SegmentedControl,
    SimpleGrid,
    Stack,
    Table,
    Text,
    Title,
    VisuallyHidden,
} from '@mantine/core';
import { AreaChart, DonutChart } from '@mantine/charts';
import { useMediaQuery } from '@mantine/hooks';
import { DatePickerInput } from '@mantine/dates';
import { IconCalendar, IconChartAreaLine } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { reportsApi } from '../../api/reports';
import { useLoad, type Loaded } from '../../hooks/useLoad';
import { useElementWidth } from '../../hooks/useMonthAxis';
import type { Polled } from '../../hooks/usePolledLoad';
import {
    EXPOSURE_DIMENSIONS,
    PORTFOLIO_HISTORY_MIN_DATE,
    type ExposureDimension,
    type ExposureReport,
    type PortfolioHistory,
    type PortfolioHistoryPoint,
    type PortfolioPeriod,
} from '../../types/analysis';
import type { Performance } from '../../types/reports';
import {
    breakdownRows,
    LISTED_SLICES,
    draggedRange,
    gainBetween,
    gainBreakdown,
    historyTicks,
    intradayTicks,
    periodKey,
    pointAt,
    RANGE_TABS,
    selectedPeriod,
    unclassifiedInstruments,
    type BreakdownRow,
    type DateRange,
    type RangeTab,
} from '../../utils/analysis';
import { gainColor, monthOf, today, useFormat, type Formatters } from '../../utils/format';
import { ChartTooltipCard, SeriesKey } from '../charts/ChartParts';
import { fittedMoneyAxis, NUMERIC_CELL, SERIES_COLOR } from '../charts/style';
import { InfoTip } from '../PerformanceTiles';
import { ChartArea, SectionCard } from '../SectionCard';
import { Empty, ErrorAlert, LoadingState } from '../states';
import { ExposureDetails, type ExposureDetailsInstrument } from './ExposureDetails';
import { sliceColor, sliceLabel } from './labels';

/** Points valued at a trade's price instead of a close: the same yellow as the "stimato" badges. */
const ESTIMATED_COLOR = 'var(--mantine-color-yellow-6)';
/** Room one x-axis label of the value chart needs ("11 dic", "gen 26", "14:00") plus a generous gap, in px. */
const CLEAN_TICK_WIDTH = 84;
/** The value line's wash: barely there, so the line itself reads first. */
const CLEAN_FILL_OPACITY = 0.07;
/** The value chart's height on its own; in a dashboard grid cell it takes the widget's height. */
const CHART_HEIGHT = 260;

/** Empty space left and right of the value chart's plot, in px. */
const CHART_SIDE_MARGIN = 12;
const CHART_TOP_MARGIN = 8;
/** What Recharts gives the x axis under the plot, in px. */
const X_AXIS_HEIGHT = 30;
/** A shorter drag is a click with an unsteady hand, in px. */
const MIN_DRAG = 8;

type ChartDrag = { from: number; to: number };

/** The chart itself, kept apart and memoized so that hovering and dragging over it don't draw it again. */
const ValueAreas = memo(function ValueAreas({
    history,
    height,
    width,
    fmt,
    onHover,
}: {
    history: PortfolioHistory;
    height: number;
    width: number;
    fmt: Formatters;
    onHover: (index: number | null) => void;
}) {
    const { t } = useTranslation();
    const points = history.points;
    const intraday = history.interval === 'INTRADAY';
    // Intraday points sit on a time axis (epoch ms), so uneven gaps between quotes keep their length; days are categories.
    const times = intraday ? points.map(p => Date.parse(p.at ?? p.date)) : [];
    // The whole trading day, so one that isn't over leaves room on the right; wider only if a quote falls outside it.
    const daySpan = history.session
        ? [
              Math.min(Date.parse(history.session.opensAt), ...times),
              Math.max(Date.parse(history.session.closesAt), ...times),
          ]
        : [times[0], times[times.length - 1]];
    const data = points.map((p, index) => ({
        x: intraday ? times[index] : p.date,
        index,
        value: p.value,
        invested: p.invested,
        estimated: p.estimated ? p.value : null,
    }));
    // No y axis: the headline above the chart carries the amounts. Fewer, airier x labels.
    const maxTicks = Math.max(2, Math.floor(((width || 320) - 24) / CLEAN_TICK_WIDTH));
    const days = intraday ? null : historyTicks(points.map(p => p.date), maxTicks);
    const xAxisProps = days
        ? {
              ticks: days.ticks,
              interval: 0,
              tickFormatter: (date: string) => (days.unit === 'month' ? fmt.monthShort(monthOf(date)) : fmt.dayShort(date)),
              axisLine: false,
          }
        : {
              type: 'number' as const,
              scale: 'time' as const,
              domain: daySpan,
              ticks: intradayTicks(daySpan, maxTicks),
              interval: 0,
              tickFormatter: (ms: number) => fmt.time(ms),
              axisLine: false,
          };
    return (
        <AreaChart
            h={height}
            data={data}
            dataKey="x"
            series={[
                { name: 'value', label: t('analysis.value.value'), color: SERIES_COLOR.investments },
                { name: 'invested', label: t('analysis.value.invested'), color: SERIES_COLOR.invested },
                { name: 'estimated', label: t('analysis.value.estimated'), color: ESTIMATED_COLOR },
            ]}
            gridAxis="none"
            tickLine="none"
            withYAxis={false}
            curveType="linear"
            strokeWidth={2}
            withDots={false}
            withGradient
            fillOpacity={CLEAN_FILL_OPACITY}
            connectNulls={false}
            // Invested is a thin dashed line over the value's faint wash; "estimated" only draws its dots on the value
            // line.
            areaProps={series =>
                series.name === 'invested'
                    ? { fill: 'none', strokeWidth: 1.5, strokeDasharray: '5 4', activeDot: false }
                    : series.name === 'estimated'
                      ? {
                            fill: 'none',
                            stroke: 'none',
                            activeDot: false,
                            dot: { r: 2.5, fill: ESTIMATED_COLOR, stroke: 'var(--mantine-color-body)', strokeWidth: 1 },
                        }
                      : { activeDot: { r: 4, strokeWidth: 2, stroke: 'var(--mantine-color-body)' } }
            }
            // Scaled to the lowest and highest amounts in the range rather than from zero, so changes are visible;
            // both lines fit, so the invested line always shows (the owner asked to keep it, 2026-12-15).
            yAxisProps={fittedMoneyAxis(points.flatMap(p => [p.value, p.invested]))}
            xAxisProps={{ ...xAxisProps, tick: { fontSize: 11, fill: 'var(--mantine-color-dimmed)' } }}
            areaChartProps={{
                margin: { top: CHART_TOP_MARGIN, right: CHART_SIDE_MARGIN, bottom: 0, left: CHART_SIDE_MARGIN },
                onMouseMove: state => {
                    const index = state?.activeTooltipIndex;
                    onHover(index == null || index === '' ? null : Number(index));
                },
                onMouseLeave: () => onHover(null),
            }}
            tooltipAnimationDuration={0}
            // No tooltip box: the headline follows the pointer; only a thin vertical guide is drawn.
            tooltipProps={{
                content: () => null,
                cursor: { stroke: 'var(--mantine-color-dimmed)', strokeWidth: 1, strokeDasharray: '3 3' },
            }}
        />
    );
});

function ValueChart({
    history,
    height,
    fmt,
    drag,
    onDrag,
    onSelect,
    onHover,
}: {
    history: PortfolioHistory;
    height: number;
    fmt: Formatters;
    /** The points the mouse is being dragged across (indexes in `history.points`), or null. */
    drag: ChartDrag | null;
    onDrag: (drag: ChartDrag | null) => void;
    /** The mouse was released after dragging from one day to another: the dates, earlier first. */
    onSelect: (range: [string, string]) => void;
    /** The point under the pointer (index in `history.points`), or null when the pointer leaves the chart. */
    onHover: (index: number | null) => void;
}) {
    const { t } = useTranslation();
    const { ref, width } = useElementWidth();
    const points = history.points;
    const intraday = history.interval === 'INTRADAY';
    // A trading day can't be narrowed: the history is asked for by date.
    const selectable = !intraday && points.length > 2;
    const selected = drag && draggedRange(points, drag) ? drag : null;
    const plotWidth = width - 2 * CHART_SIDE_MARGIN;
    // Where the mouse button went down; null when it is up.
    const [press, setPress] = useState<{ x: number; plotLeft: number } | null>(null);
    // Followed on the window, so the mouse can leave the chart meanwhile, and from its position rather than the chart's
    // own events, which skip quick moves.
    useEffect(() => {
        if (!press) return;
        const count = points.length;
        const dragTo = (x: number): ChartDrag | null =>
            Math.abs(x - press.x) < MIN_DRAG
                ? null
                : {
                      from: pointAt(press.x - press.plotLeft, plotWidth, count),
                      to: pointAt(x - press.plotLeft, plotWidth, count),
                  };
        const move = (event: MouseEvent) => onDrag(dragTo(event.clientX));
        const release = (event: MouseEvent) => {
            const released = dragTo(event.clientX);
            const range = released && draggedRange(points, released);
            setPress(null);
            onDrag(null);
            if (range) onSelect(range);
        };
        window.addEventListener('mousemove', move);
        window.addEventListener('mouseup', release);
        return () => {
            window.removeEventListener('mousemove', move);
            window.removeEventListener('mouseup', release);
        };
    });
    const onPress = (event: ReactMouseEvent<HTMLElement>) => {
        if (event.button !== 0) return;
        setPress({ x: event.clientX, plotLeft: event.currentTarget.getBoundingClientRect().left + CHART_SIDE_MARGIN });
    };
    const last = points[points.length - 1];
    const summary = intraday
        ? t('analysis.value.summaryIntraday', { value: fmt.money(last.value), invested: fmt.money(last.invested), time: fmt.time(last.at) })
        : t('analysis.value.summary', { value: fmt.money(last.value), invested: fmt.money(last.invested), date: fmt.date(last.date) });
    return (
        <Box
            ref={ref}
            role="img"
            aria-label={summary}
            onMouseDown={selectable ? onPress : undefined}
            style={{ position: 'relative', ...(selectable && { cursor: 'crosshair', userSelect: 'none' }) }}
        >
            <ValueAreas history={history} height={height} width={width} fmt={fmt} onHover={onHover} />
            {selected && (
                <Box
                    aria-hidden
                    style={{
                        position: 'absolute',
                        pointerEvents: 'none',
                        top: CHART_TOP_MARGIN,
                        height: height - CHART_TOP_MARGIN - X_AXIS_HEIGHT,
                        left: CHART_SIDE_MARGIN + (Math.min(selected.from, selected.to) / (points.length - 1)) * plotWidth,
                        width: (Math.abs(selected.to - selected.from) / (points.length - 1)) * plotWidth,
                        backgroundColor: `color-mix(in srgb, ${SERIES_COLOR.investments} 20%, transparent)`,
                        borderInline: `1px solid ${SERIES_COLOR.investments}`,
                    }}
                />
            )}
        </Box>
    );
}

/**
 * Above the value chart: the value in large type and what the investments earned in the period shown, in € and %, up to
 * the point under the pointer (or else the latest one), with the period's dates; while dragging, between the two dates.
 */
function ValueHeadline({
    point,
    earned,
    caption,
    showEstimated,
    fmt,
}: {
    point: PortfolioHistoryPoint;
    earned: { gain: number | null; returnOnInvested: number | null };
    caption: string;
    showEstimated: boolean;
    fmt: Formatters;
}) {
    const { t } = useTranslation();
    const gainText =
        fmt.signedMoney(earned.gain) + (earned.returnOnInvested == null ? '' : ` (${fmt.signedFraction(earned.returnOnInvested)})`);
    return (
        <Stack gap={2} style={{ flex: 'none' }} aria-live="polite">
            <Text fz={28} fw={700} lh={1.15} style={NUMERIC_CELL}>
                {fmt.money(point.value)}
            </Text>
            <Group gap="xs" wrap="wrap" align="baseline">
                <Text component="div" fw={600} c={gainColor(earned.gain)} style={NUMERIC_CELL}>
                    <InfoTip label={gainText} help={t('analysis.value.gainHelp')} />
                </Text>
                <Group gap={6} wrap="nowrap" align="center">
                    <Box
                        component="span"
                        aria-hidden
                        w={14}
                        style={{ display: 'inline-block', borderTop: `2px dashed ${SERIES_COLOR.invested}`, flexShrink: 0 }}
                    />
                    <Text size="sm" c="dimmed" style={NUMERIC_CELL}>
                        {t('analysis.value.investedAmount', { amount: fmt.money(point.invested) })}
                    </Text>
                </Group>
                {showEstimated && point.estimated && (
                    <Group gap={4} wrap="nowrap" align="center">
                        <Box component="span" aria-hidden w={7} h={7} bg={ESTIMATED_COLOR} style={{ display: 'inline-block', borderRadius: '50%' }} />
                        <Text size="xs" c="dimmed">
                            {t('analysis.value.estimated')}
                        </Text>
                    </Group>
                )}
            </Group>
            <Text size="xs" c="dimmed">
                {caption}
            </Text>
        </Stack>
    );
}

/** Market value against the money invested over a chosen range: one session's prices, days, or weeks. */
export function ValueOverTime({ version, quotesAt }: { version: number; quotesAt: number }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [tab, setTab] = useState<RangeTab>('1D');
    // Kept while switching to other tabs and back.
    const [custom, setCustom] = useState<DateRange>([null, null]);
    // The last complete selection: the custom tab without both dates keeps the previous chart (dimmed) meanwhile.
    const [requested, setRequested] = useState<PortfolioPeriod>({ range: '1D' });
    const [maxDate] = useState(today);
    // The point under the pointer, shown in the headline, and the period it belongs to; null shows the latest one.
    const [hovered, setHovered] = useState<{ period: string | null; index: number } | null>(null);
    const [drag, setDrag] = useState<ChartDrag | null>(null);
    const selected = selectedPeriod(tab, custom);
    const select = (nextTab: RangeTab, nextCustom: DateRange) => {
        setTab(nextTab);
        setCustom(nextCustom);
        const period = selectedPeriod(nextTab, nextCustom);
        if (period && periodKey(period) !== periodKey(requested)) setRequested(period);
    };
    const loader = useCallback(() => {
        void version; // trades changed: load again
        void quotesAt; // the polled performance arrived, with fresh quotes: today's point moves too
        return reportsApi.portfolioHistory(requested).then(data => ({ key: periodKey(requested), data }));
    }, [requested, version, quotesAt]);
    const loaded = useLoad(loader);
    // Dimmed while the chart shows another selection than the controls (loading it, or custom dates still missing),
    // not on the background reload of each quote poll.
    const history = {
        ...loaded,
        data: loaded.data?.data ?? null,
        stale: loaded.data?.key !== periodKey(selected),
    };
    const points = history.data?.points ?? [];
    const shownPeriod = loaded.data?.key ?? null;
    const hover = hovered && hovered.period === shownPeriod ? hovered.index : null;
    const onHover = useCallback(
        (index: number | null) => setHovered(index == null ? null : { period: shownPeriod, index }),
        [shownPeriod],
    );
    const intraday = history.data?.interval === 'INTRADAY';
    const anyEstimated = points.some(p => p.estimated);
    const dragged = drag && draggedRange(points, drag);
    // The point the headline is about: the end of the dates being dragged across, the hovered one, or the latest.
    const point = (dragged && drag ? points[Math.max(drag.from, drag.to)] : points[hover ?? -1]) ?? points[points.length - 1];
    const earned = dragged && drag ? gainBetween(points[Math.min(drag.from, drag.to)], point) : point;
    const hovering = hover != null && hover < points.length;
    const caption = (() => {
        if (!history.data || !point) return '';
        if (intraday) return hovering ? fmt.time(point.at) : t('analysis.value.session', { day: fmt.weekdayDayMonth(history.data.to) });
        const [from, to] = dragged ?? [history.data.from, point.date];
        return from === to ? fmt.date(to) : t('analysis.value.customRange', { from: fmt.date(from), to: fmt.date(to) });
    })();

    return (
        <SectionCard
            title={t('analysis.value.title')}
            titleOrder={3}
            h="100%"
            actions={
                <SegmentedControl
                    size="xs"
                    value={tab}
                    onChange={value => select(value as RangeTab, custom)}
                    aria-label={t('analysis.value.rangeLabel')}
                    data={RANGE_TABS.map(value => ({
                        value,
                        label:
                            value === 'CUSTOM' ? (
                                // One text line tall, so the button is as high as the ones with text.
                                <Center h="1lh">
                                    <IconCalendar size={14} aria-hidden />
                                    <VisuallyHidden>{t('analysis.ranges.CUSTOM')}</VisuallyHidden>
                                </Center>
                            ) : (
                                t(`analysis.ranges.${value}`)
                            ),
                    }))}
                />
            }
        >
            {tab === 'CUSTOM' && (
                <Stack gap={4} mb="xs" style={{ flex: 'none' }}>
                    <DatePickerInput
                        type="range"
                        size="xs"
                        aria-label={t('analysis.ranges.CUSTOM')}
                        placeholder={t('analysis.value.customPlaceholder')}
                        valueFormat="DD/MM/YYYY"
                        leftSection={<IconCalendar size={14} />}
                        minDate={PORTFOLIO_HISTORY_MIN_DATE}
                        maxDate={maxDate}
                        value={custom}
                        onChange={([start, end]) => select('CUSTOM', [start, end])}
                        // Not the picker's own clear button: that one can't be told from its selection being reset.
                        rightSectionPointerEvents="all"
                        rightSection={
                            (custom[0] || custom[1]) && (
                                <CloseButton size="xs" aria-label={t('analysis.value.clearCustom')} onClick={() => select('ALL', [null, null])} />
                            )
                        }
                        maw={260}
                    />
                    {!selected && (
                        <Text size="xs" c="dimmed">
                            {t('analysis.value.customHint')}
                        </Text>
                    )}
                </Stack>
            )}
            {history.error && <ErrorAlert message={history.error} onRetry={history.reload} />}
            {!history.data ? (
                !history.error && <LoadingState />
            ) : intraday && points.length < 2 ? (
                <Text size="sm" c="dimmed" py="md" style={{ opacity: history.stale ? 0.6 : 1 }}>
                    {t('analysis.value.intradayEmpty')}
                </Text>
            ) : points.length === 0 ? (
                <Empty title={t('analysis.value.empty')} description={t('analysis.value.emptyHint')} icon={<IconChartAreaLine size={32} stroke={1.5} />} />
            ) : (
                <Stack gap="xs" style={{ flex: 1, minHeight: 0, opacity: history.stale ? 0.6 : 1, transition: 'opacity 150ms' }}>
                    <ValueHeadline
                        point={point}
                        earned={earned}
                        caption={caption}
                        showEstimated={anyEstimated}
                        fmt={fmt}
                    />
                    <ChartArea height={CHART_HEIGHT}>
                        {height =>
                            history.data && (
                                <ValueChart
                                    // A new period starts clean, without the guide line of the point that was hovered before.
                                    key={shownPeriod}
                                    history={history.data}
                                    height={height}
                                    fmt={fmt}
                                    drag={drag}
                                    onDrag={setDrag}
                                    onSelect={range => select('CUSTOM', range)}
                                    onHover={onHover}
                                />
                            )
                        }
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

/**
 * Since the first trade: unrealized + realized = gross (fees already inside), minus taxes paid and estimated = net. Losses
 * the estimate can't use (they never offset fund/ETF gains) show apart, as a future credit outside the net.
 */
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
                    {figures.offsettableLosses > 0 && (
                        <GainLine
                            label={
                                <InfoTip
                                    label={t('analysis.gains.offsettableLosses')}
                                    help={t('analysis.gains.offsettableLossesHelp', { credit: fmt.money(figures.lossTaxCredit) })}
                                />
                            }
                            sub
                        >
                            {fmt.money(figures.offsettableLosses)}
                        </GainLine>
                    )}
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
        row.kind === 'other' ? t('analysis.breakdown.otherHelp', { listed: LISTED_SLICES }) : row.kind === 'unclassified' ? t('analysis.breakdown.unclassifiedHelp') : null;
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

/** The positions without weights for a dimension, each with a button that opens its read-only exposure details. */
function ToClassify({
    data,
    dimension,
    onOpen,
}: {
    data: ExposureReport;
    dimension: ExposureDimension;
    onOpen: (instrument: ExposureDetailsInstrument) => void;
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
                                onClick={() => onOpen({ id: i.instrumentId, name: i.name, assetClass: i.assetClass })}
                                aria-label={`${t('analysis.breakdown.details')} (${i.name})`}
                            >
                                {t('analysis.breakdown.details')}
                            </Button>
                        </Group>
                    ))}
                </>
            )}
        </Stack>
    );
}

/** Investments' breakdowns: the dimension picker, and the positions without weights with their exposure details. */
function ClassifiableBreakdowns({ version, quotesAt }: { version: number; quotesAt: number }) {
    const { t } = useTranslation();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const [dimension, setDimension] = useState<ExposureDimension>('COUNTRY');
    const [viewing, setViewing] = useState<ExposureDetailsInstrument | null>(null);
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
                {data => <ToClassify data={data} dimension={dimension} onOpen={setViewing} />}
            </Breakdowns>
            <Modal
                opened={viewing !== null}
                onClose={() => setViewing(null)}
                title={t('exposure.title', { name: viewing?.name ?? '' })}
                size="xl"
                fullScreen={isMobile}
                radius={isMobile ? 0 : 'md'}
            >
                {viewing !== null && <ExposureDetails key={viewing.id} instrument={viewing} onClose={() => setViewing(null)} />}
            </Modal>
        </>
    );
}

/**
 * The "Analisi" section of the Investments page: the gain breakdown and the breakdowns by country, region, sector and
 * currency (value over time is at the top of the page). `version` changes when trades change.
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
                <GainBreakdownCard performance={performance} />
                <ClassifiableBreakdowns version={version} quotesAt={performance.now} />
            </Stack>
        </Box>
    );
}
