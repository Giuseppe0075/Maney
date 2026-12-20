import { useMemo, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { Anchor, Badge, Group, SegmentedControl, Stack, Table, Text, Tooltip } from '@mantine/core';
import { CompositeChart } from '@mantine/charts';
import { IconAlertTriangle, IconChartAreaLine } from '@tabler/icons-react';
import { Trans, useTranslation } from 'react-i18next';
import type { Loaded } from '../../../hooks/useLoad';
import { useMonthAxis } from '../../../hooks/useMonthAxis';
import type { NetWorthHistory, NetWorthMonth } from '../../../types/reports';
import { gainColor, useFormat, type Formatters } from '../../../utils/format';
import { estimatedNames, HISTORY_RANGES, monthsInRange, type HistoryRange } from '../../../utils/reports';
import { ChartTooltipCard, type TooltipRow } from '../../charts/ChartParts';
import {
    AREA_FILL_OPACITY,
    CHART_CHROME,
    LINE_CHART_MARGIN,
    moneyAxis,
    NUMERIC_CELL,
    SERIES_COLOR,
    STICKY_CELL,
} from '../../charts/style';
import { PATHS } from '../../layout/nav';
import { ChartArea, SectionCard } from '../../SectionCard';
import { Empty, ErrorAlert, LoadingState } from '../../states';

/** A sheet figure further than this from Maney's (in €) is flagged. */
const DIFFERENCE_TOLERANCE = 1;
/** The chart's height on its own (phone stack); in a grid cell it takes the widget's height. */
const CHART_HEIGHT = 280;

const FILL = { flex: 1, minHeight: 0 } as const;

function RangeControl({ range, onChange }: { range: HistoryRange; onChange: (range: HistoryRange) => void }) {
    const { t } = useTranslation();
    return (
        <SegmentedControl
            size="xs"
            value={range}
            onChange={value => onChange(value as HistoryRange)}
            aria-label={t('dashboard.range.label')}
            data={HISTORY_RANGES.map(value => ({ value, label: t(`dashboard.range.${value}`) }))}
        />
    );
}

/** The history's loading, error and empty states around the months of the chosen range. */
function HistoryBody({
    history,
    range,
    children,
}: {
    /** Null until the shared history is requested. */
    history: Loaded<NetWorthHistory> | null;
    range: HistoryRange;
    children: (months: NetWorthMonth[]) => ReactNode;
}) {
    const { t } = useTranslation();
    const data = history?.data ?? null;
    const error = history?.error ?? null;
    const months = useMemo(() => monthsInRange(data?.months ?? [], range), [data, range]);
    return (
        <>
            {error && history && <ErrorAlert message={error} onRetry={history.reload} />}
            {!data ? (
                !error && <LoadingState />
            ) : data.months.length === 0 ? (
                <Empty title={t('dashboard.noHistory')} icon={<IconChartAreaLine size={32} stroke={1.5} />}>
                    <Text size="sm" c="dimmed" ta="center" maw={420}>
                        <Trans
                            i18nKey="dashboard.noHistoryHint"
                            components={{
                                accounts: <Anchor component={Link} to={PATHS.liquidity} />,
                                import: <Anchor component={Link} to={PATHS.import} />,
                            }}
                        />
                    </Text>
                </Empty>
            ) : (
                <Stack gap="sm" style={{ ...FILL, opacity: history?.loading ? 0.6 : 1, transition: 'opacity 150ms' }}>
                    {children(months)}
                </Stack>
            )}
        </>
    );
}

function HistoryChart({ months, height, fmt }: { months: NetWorthMonth[]; height: number; fmt: Formatters }) {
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
                h={height}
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

/** Month-end net worth as stacked areas against the money invested, with its own range. */
export function NetWorthHistoryCard({ history, hasOtherAssets }: { history: Loaded<NetWorthHistory> | null; hasOtherAssets: boolean }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [range, setRange] = useState<HistoryRange>('1Y');
    return (
        <SectionCard title={t('dashboard.history')} actions={<RangeControl range={range} onChange={setRange} />}>
            <HistoryBody history={history} range={range}>
                {months => (
                    <>
                        <ChartArea height={CHART_HEIGHT}>{height => <HistoryChart months={months} height={height} fmt={fmt} />}</ChartArea>
                        <Stack gap={2}>
                            {months.some(m => m.partial) && (
                                <Text size="xs" c="dimmed">
                                    {t('dashboard.partialFootnote')}
                                </Text>
                            )}
                            {months.some(m => estimatedNames(m).length > 0) && (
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
                    </>
                )}
            </HistoryBody>
        </SectionCard>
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

/** The month ends as a table, next to the sheet's own figures when they were imported, with its own range. */
export function MonthTableCard({ history }: { history: Loaded<NetWorthHistory> | null }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [range, setRange] = useState<HistoryRange>('1Y');
    return (
        <SectionCard title={t('dashboard.monthTable')} actions={<RangeControl range={range} onChange={setRange} />}>
            <HistoryBody history={history} range={range}>
                {months => <MonthTable months={months} fmt={fmt} />}
            </HistoryBody>
        </SectionCard>
    );
}
