import { Fragment, useCallback, useMemo, useState } from 'react';
import {
    ActionIcon,
    Box,
    Card,
    Group,
    SegmentedControl,
    Select,
    SimpleGrid,
    Stack,
    Table,
    Text,
    Title,
} from '@mantine/core';
import { MonthPickerInput } from '@mantine/dates';
import { BarChart, LineChart } from '@mantine/charts';
import { IconChartBar, IconChevronDown, IconChevronRight } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { reportsApi } from '../api/reports';
import { transactionsApi } from '../api/transactions';
import { ChartTooltipCard, MeterBar } from '../components/charts/ChartParts';
import {
    CHART_CHROME,
    LINE_CHART_MARGIN,
    MAX_BAR_WIDTH,
    moneyAxis,
    NUMERIC_CELL,
    SERIES_COLOR,
    STICKY_CELL,
} from '../components/charts/style';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useLoad } from '../hooks/useLoad';
import { useMonthAxis } from '../hooks/useMonthAxis';
import type { CashFlow, CashFlowCategory, CashFlowSubcategory } from '../types/reports';
import { addMonths, gainColor, monthOf, today, useFormat, type Formatters } from '../utils/format';
import { monthSpan, savingsRateAxis, topCategories, trimLeadingEmptyMonths } from '../utils/reports';

/** The API's limit for one cash-flow request. */
const MAX_MONTHS = 120;
const TOP_COUNT = 6;

type Mode = 'year' | 'custom' | 'all';

/** The month of the user's oldest transaction (the list is newest first), or null without transactions. */
async function firstTransactionMonth(): Promise<string | null> {
    const newest = await transactionsApi.list({ size: 1 });
    if (newest.totalItems === 0) return null;
    const oldest = await transactionsApi.list({ size: 1, page: newest.totalItems - 1 });
    return oldest.items[0] ? monthOf(oldest.items[0].date) : null;
}

function categoryLabel(row: { name: string | null; emoji: string | null }, fallback: string) {
    return `${row.emoji ? `${row.emoji} ` : ''}${row.name ?? fallback}`;
}

function IncomeExpenseChart({ cashFlow, fmt }: { cashFlow: CashFlow; fmt: Formatters }) {
    const { t } = useTranslation();
    const totals = cashFlow.totals;
    const data = cashFlow.months.map((month, i) => ({
        month,
        label: fmt.monthShort(month),
        income: totals.income[i],
        expense: -totals.expense[i],
    }));
    const { ref: axisRef, xAxisProps: monthAxis } = useMonthAxis(data.map(d => d.label));
    return (
        <div ref={axisRef}>
            <BarChart
                h={260}
                data={data}
                dataKey="label"
                series={[
                    { name: 'income', label: t('reports.income'), color: SERIES_COLOR.income },
                    { name: 'expense', label: t('reports.expense'), color: SERIES_COLOR.expense },
                ]}
                {...CHART_CHROME}
                maxBarWidth={MAX_BAR_WIDTH}
                barProps={{ radius: [4, 4, 0, 0] }}
                withLegend
                legendProps={{ verticalAlign: 'top', height: 36 }}
                valueFormatter={value => fmt.compactMoney(value)}
                yAxisProps={moneyAxis(data.flatMap(d => [d.income, d.expense]))}
                xAxisProps={monthAxis}
                tooltipAnimationDuration={0}
                tooltipProps={{
                    content: ({ payload }) => {
                        const row = payload?.[0]?.payload as { month: string } | undefined;
                        const i = row ? cashFlow.months.indexOf(row.month) : -1;
                        if (i < 0) return null;
                        return (
                            <ChartTooltipCard
                                title={fmt.month(row!.month)}
                                rows={[
                                    { key: 'in', color: SERIES_COLOR.income, label: t('reports.income'), value: fmt.money(totals.income[i]) },
                                    { key: 'out', color: SERIES_COLOR.expense, label: t('reports.expense'), value: fmt.money(-totals.expense[i]) },
                                    { key: 'net', label: t('reports.net'), value: fmt.signedMoney(totals.net[i]), strong: true },
                                    { key: 'rate', label: t('reports.savingsRate'), value: fmt.fraction(totals.savingsRate[i]) },
                                ]}
                            />
                        );
                    },
                }}
            />
        </div>
    );
}

/** The savings rate gets its own chart under the bars: a percentage never shares an axis with euros. */
function SavingsRateChart({ cashFlow, fmt }: { cashFlow: CashFlow; fmt: Formatters }) {
    const { t } = useTranslation();
    const data = cashFlow.months.map((month, i) => ({
        month,
        label: fmt.monthShort(month),
        savingsRate: cashFlow.totals.savingsRate[i],
    }));
    const { ticks, clipped } = savingsRateAxis(cashFlow.totals.savingsRate);
    const { ref: axisRef, xAxisProps: monthAxis } = useMonthAxis(data.map(d => d.label));
    return (
        <div ref={axisRef}>
            <LineChart
                h={170}
                data={data}
                dataKey="label"
                series={[{ name: 'savingsRate', label: t('reports.savingsRate'), color: SERIES_COLOR.savingsRate }]}
                {...CHART_CHROME}
                curveType="linear"
                connectNulls={false}
                lineChartProps={{ margin: LINE_CHART_MARGIN }}
                dotProps={{ r: 4, strokeWidth: 2, stroke: 'var(--mantine-color-body)' }}
                valueFormatter={value => fmt.fraction(value, 0)}
                yAxisProps={{
                    width: 72,
                    allowDataOverflow: true,
                    ticks,
                    domain: [ticks[0], ticks[ticks.length - 1]],
                }}
                xAxisProps={monthAxis}
                referenceLines={[{ y: 0, color: 'gray.5' }]}
                tooltipAnimationDuration={0}
                tooltipProps={{
                    content: ({ payload }) => {
                        const row = payload?.[0]?.payload as { month: string; savingsRate: number | null } | undefined;
                        if (!row) return null;
                        return (
                            <ChartTooltipCard
                                title={fmt.month(row.month)}
                                rows={[
                                    {
                                        key: 'rate',
                                        color: SERIES_COLOR.savingsRate,
                                        kind: 'line',
                                        label: t('reports.savingsRate'),
                                        value: row.savingsRate == null ? t('reports.noIncome') : fmt.fraction(row.savingsRate),
                                    },
                                ]}
                            />
                        );
                    },
                }}
            />
            {clipped && (
                <Text size="xs" c="dimmed">
                    {t('reports.rateClipped')}
                </Text>
            )}
        </div>
    );
}

function AmountCells({ amounts, total, fmt, strong }: { amounts: number[]; total: number; fmt: Formatters; strong?: boolean }) {
    return (
        <>
            {amounts.map((value, i) => (
                <Table.Td key={i} ta="right" style={NUMERIC_CELL} c={value === 0 ? 'dimmed' : undefined}>
                    {value === 0 ? '·' : fmt.amount(value)}
                </Table.Td>
            ))}
            <Table.Td ta="right" style={NUMERIC_CELL} fw={strong ? 700 : 600}>
                {fmt.amount(total)}
            </Table.Td>
        </>
    );
}

/** Months × categories like the sheet's E/U tab, with subcategories that open under their category. */
function Pivot({ cashFlow, fmt }: { cashFlow: CashFlow; fmt: Formatters }) {
    const { t } = useTranslation();
    const [open, setOpen] = useState<Set<string>>(() => new Set());
    const rowKey = (c: CashFlowCategory) => String(c.categoryId);
    const toggle = (key: string) =>
        setOpen(previous => {
            const next = new Set(previous);
            if (next.has(key)) next.delete(key);
            else next.add(key);
            return next;
        });
    const totals = cashFlow.totals;
    const subLabel = (s: CashFlowSubcategory) => categoryLabel(s, t('reports.other'));
    const footer: { key: string; label: string; amounts: (number | null)[]; total: number | null; rate?: boolean }[] = [
        { key: 'income', label: t('reports.income'), amounts: totals.income, total: totals.incomeTotal },
        { key: 'expense', label: t('reports.expense'), amounts: totals.expense, total: totals.expenseTotal },
        { key: 'net', label: t('reports.net'), amounts: totals.net, total: totals.netTotal },
        { key: 'rate', label: t('reports.savingsRate'), amounts: totals.savingsRate, total: totals.savingsRateTotal, rate: true },
    ];

    return (
        <Table.ScrollContainer minWidth={Math.max(480, 160 + cashFlow.months.length * 96 + 110)}>
            <Table verticalSpacing={4} highlightOnHover fz="sm">
                <Table.Thead>
                    <Table.Tr>
                        <Table.Th style={{ ...STICKY_CELL, minWidth: 150, maxWidth: 220 }}>{t('reports.category')}</Table.Th>
                        {cashFlow.months.map(month => (
                            <Table.Th key={month} ta="right" style={{ whiteSpace: 'nowrap' }}>
                                {fmt.monthShort(month)}
                            </Table.Th>
                        ))}
                        <Table.Th ta="right">{t('reports.total')}</Table.Th>
                    </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                    {cashFlow.categories.map(category => {
                        const key = rowKey(category);
                        const expanded = open.has(key);
                        const label = categoryLabel(category, t('reports.uncategorized'));
                        return (
                            <Fragment key={key}>
                                <Table.Tr>
                                    <Table.Th scope="row" style={STICKY_CELL} fw={500}>
                                        <Group gap={4} wrap="nowrap">
                                            {category.subcategories.length > 0 ? (
                                                <ActionIcon
                                                    variant="subtle"
                                                    color="gray"
                                                    size="sm"
                                                    onClick={() => toggle(key)}
                                                    aria-expanded={expanded}
                                                    aria-label={t(expanded ? 'reports.collapse' : 'reports.expand', { name: label })}
                                                >
                                                    {expanded ? <IconChevronDown size={16} /> : <IconChevronRight size={16} />}
                                                </ActionIcon>
                                            ) : (
                                                <Box w={22} />
                                            )}
                                            <Text span size="sm" fw={500} lineClamp={1}>
                                                {label}
                                            </Text>
                                        </Group>
                                    </Table.Th>
                                    <AmountCells amounts={category.amounts} total={category.total} fmt={fmt} />
                                </Table.Tr>
                                {expanded &&
                                    category.subcategories.map(sub => (
                                        <Table.Tr key={`${key}-${sub.categoryId}`}>
                                            <Table.Th scope="row" style={STICKY_CELL} fw={400} pl={40}>
                                                <Text span size="sm" c="dimmed" lineClamp={1}>
                                                    {subLabel(sub)}
                                                </Text>
                                            </Table.Th>
                                            <AmountCells amounts={sub.amounts} total={sub.total} fmt={fmt} />
                                        </Table.Tr>
                                    ))}
                            </Fragment>
                        );
                    })}
                </Table.Tbody>
                <Table.Tfoot>
                    {footer.map((row, index) => (
                        <Table.Tr key={row.key} style={index === 0 ? { borderTop: '2px solid var(--mantine-color-default-border)' } : undefined}>
                            <Table.Th scope="row" style={STICKY_CELL}>
                                {row.label}
                            </Table.Th>
                            {row.amounts.map((value, i) => (
                                <Table.Td
                                    key={i}
                                    ta="right"
                                    fw={600}
                                    style={NUMERIC_CELL}
                                    c={row.key === 'net' ? gainColor(value) : undefined}
                                >
                                    {row.rate ? fmt.fraction(value) : fmt.amount(value)}
                                </Table.Td>
                            ))}
                            <Table.Td ta="right" fw={700} style={NUMERIC_CELL} c={row.key === 'net' ? gainColor(row.total) : undefined}>
                                {row.rate ? fmt.fraction(row.total) : fmt.amount(row.total)}
                            </Table.Td>
                        </Table.Tr>
                    ))}
                </Table.Tfoot>
            </Table>
        </Table.ScrollContainer>
    );
}

/** The biggest categories on one side (income or expense) as ranked bars with amount and share. */
function TopList({
    title,
    rows,
    total,
    color,
    fmt,
}: {
    title: string;
    rows: CashFlowCategory[];
    total: number;
    color: string;
    fmt: Formatters;
}) {
    const { t } = useTranslation();
    const max = rows.length > 0 ? Math.abs(rows[0].total) : 0;
    return (
        <Card withBorder component="section">
            <Title order={3} size="h5" mb="sm">
                {title}
            </Title>
            {rows.length === 0 ? (
                <Text size="sm" c="dimmed">
                    {t('reports.noneInRange')}
                </Text>
            ) : (
                <Stack gap="sm" component="ol" m={0} p={0} style={{ listStyle: 'none' }}>
                    {rows.map(row => {
                        const value = Math.abs(row.total);
                        const share = total !== 0 ? value / Math.abs(total) : null;
                        return (
                            <Box component="li" key={String(row.categoryId)}>
                                <Group justify="space-between" gap="xs" wrap="nowrap" mb={4}>
                                    <Text size="sm" lineClamp={1}>
                                        {categoryLabel(row, t('reports.uncategorized'))}
                                    </Text>
                                    <Group gap={8} wrap="nowrap" style={NUMERIC_CELL}>
                                        <Text size="sm" fw={600}>
                                            {fmt.money(value)}
                                        </Text>
                                        <Text size="xs" c="dimmed" w={52} ta="right">
                                            {fmt.fraction(share)}
                                        </Text>
                                    </Group>
                                </Group>
                                <MeterBar value={value} max={max} color={color} />
                            </Box>
                        );
                    })}
                </Stack>
            )}
        </Card>
    );
}

function RangePicker({
    mode,
    setMode,
    year,
    setYear,
    years,
    custom,
    setCustom,
    historyKnown,
}: {
    mode: Mode;
    setMode: (mode: Mode) => void;
    year: string;
    setYear: (year: string) => void;
    years: string[];
    custom: [string | null, string | null];
    setCustom: (range: [string | null, string | null]) => void;
    /** False until the first transaction month is known: "all" and the year list depend on it. */
    historyKnown: boolean;
}) {
    const { t } = useTranslation();
    return (
        <Group align="flex-end" gap="sm" wrap="wrap" mb="md">
            <SegmentedControl
                value={mode}
                onChange={value => setMode(value as Mode)}
                aria-label={t('reports.range.label')}
                data={[
                    { value: 'year', label: t('reports.range.year') },
                    { value: 'all', label: t('reports.range.all'), disabled: !historyKnown },
                    { value: 'custom', label: t('reports.range.custom') },
                ]}
            />
            {mode === 'year' && (
                <Select
                    aria-label={t('reports.range.year')}
                    data={years}
                    value={year}
                    onChange={value => value && setYear(value)}
                    allowDeselect={false}
                    disabled={!historyKnown}
                    w={110}
                />
            )}
            {mode === 'custom' && (
                <MonthPickerInput
                    type="range"
                    aria-label={t('reports.range.custom')}
                    placeholder={t('reports.range.pick')}
                    valueFormat="MMM YYYY"
                    allowSingleDateInRange
                    value={custom}
                    onChange={value => setCustom([value[0], value[1]])}
                    miw={220}
                />
            )}
        </Group>
    );
}

/** Income and expenses: monthly bars, savings rate, the E/U pivot and the top categories for a chosen range. */
export function ReportsPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { version } = useData();
    const [current] = useState(() => monthOf(today()));
    const [mode, setMode] = useState<Mode>('year');
    const [year, setYear] = useState(() => current.slice(0, 4));
    const [custom, setCustom] = useState<[string | null, string | null]>([null, null]);

    // Only for the year list and "all time". `version` (bumped when transactions change) only triggers a reload.
    const firstLoader = useCallback(() => {
        void version;
        return firstTransactionMonth();
    }, [version]);
    const first = useLoad(firstLoader);
    // Known once answered (null: no transactions yet), or from an earlier answer while a reload runs or failed.
    const historyKnown = first.data !== null || (!first.loading && first.error === null);
    const firstMonth = first.data ?? current;

    const years = useMemo(() => {
        const list: string[] = [];
        for (let y = Number(current.slice(0, 4)); y >= Number(firstMonth.slice(0, 4)); y--) list.push(String(y));
        return list;
    }, [current, firstMonth]);

    const range = useMemo((): { from: string; to: string; clamped: boolean } | null => {
        if (mode === 'year') {
            const to = `${year}-12` < current ? `${year}-12` : current;
            return { from: `${year}-01`, to, clamped: false };
        }
        if (mode === 'all') {
            if (!historyKnown) return null;
            const from = firstMonth < current ? firstMonth : current;
            const clamped = monthSpan(from, current) > MAX_MONTHS;
            return { from: clamped ? addMonths(current, 1 - MAX_MONTHS) : from, to: current, clamped };
        }
        const [start, end] = custom;
        if (!start || !end) return null;
        const from = monthOf(start);
        const to = monthOf(end);
        const clamped = monthSpan(from, to) > MAX_MONTHS;
        return { from: clamped ? addMonths(to, 1 - MAX_MONTHS) : from, to, clamped };
    }, [mode, year, current, firstMonth, custom, historyKnown]);

    const from = range?.from;
    const to = range?.to;
    const loader = useCallback(() => {
        void version; // reload trigger, as above
        return from && to ? reportsApi.cashFlow(from, to) : Promise.resolve(null);
    }, [from, to, version]);
    const cashFlow = useLoad(loader);
    // useLoad keeps the last answer: after a range change it belongs to the old range until the new one arrives.
    const answered = cashFlow.data;
    const matchesRange =
        answered !== null &&
        range !== null &&
        answered.months[0] === range.from &&
        answered.months[answered.months.length - 1] === range.to;
    // Old data stays (dimmed) while the new range loads, but not under an error: it would pass for the new range.
    const shownAnswer = matchesRange || (answered !== null && cashFlow.error === null) ? answered : null;
    // "All time" starts at the oldest transaction, often an opening balance: skip the months that count nothing.
    const data = useMemo(
        () => (shownAnswer && mode === 'all' ? trimLeadingEmptyMonths(shownAnswer) : shownAnswer),
        [shownAnswer, mode],
    );
    const dimmed = cashFlow.loading || !matchesRange;

    const topIncome = useMemo(() => topCategories(data?.categories ?? [], 'income', TOP_COUNT), [data]);
    const topExpense = useMemo(() => topCategories(data?.categories ?? [], 'expense', TOP_COUNT), [data]);

    return (
        <>
            <PageHeader title={t('reports.title')} />
            <RangePicker
                mode={mode}
                setMode={setMode}
                year={year}
                setYear={setYear}
                years={years}
                custom={custom}
                setCustom={setCustom}
                historyKnown={historyKnown}
            />
            {first.error && <ErrorAlert message={first.error} onRetry={first.reload} />}
            {range?.clamped && (
                <Text size="sm" c="dimmed" mb="sm">
                    {t('reports.range.clamped', { count: MAX_MONTHS, from: fmt.month(range.from) })}
                </Text>
            )}
            {cashFlow.error && <ErrorAlert message={cashFlow.error} onRetry={cashFlow.reload} />}
            {!range ? (
                mode === 'custom' ? (
                    <Text size="sm" c="dimmed">
                        {t('reports.range.pickHint')}
                    </Text>
                ) : (
                    !first.error && <LoadingState />
                )
            ) : !data ? (
                !cashFlow.error && <LoadingState />
            ) : data.categories.length === 0 ? (
                <Empty
                    title={t('reports.empty')}
                    description={t('reports.emptyHint', { from: fmt.month(data.months[0]), to: fmt.month(data.months[data.months.length - 1]) })}
                    icon={<IconChartBar size={32} stroke={1.5} />}
                />
            ) : (
                <Stack gap="md" aria-busy={dimmed} style={{ opacity: dimmed ? 0.6 : 1, transition: 'opacity 150ms' }}>
                    <SimpleGrid cols={{ base: 2, sm: 4 }} spacing="sm">
                        {[
                            { key: 'in', label: t('reports.income'), value: fmt.money(data.totals.incomeTotal) },
                            { key: 'out', label: t('reports.expense'), value: fmt.money(-data.totals.expenseTotal) },
                            { key: 'net', label: t('reports.net'), value: fmt.signedMoney(data.totals.netTotal), color: gainColor(data.totals.netTotal) },
                            { key: 'rate', label: t('reports.savingsRate'), value: fmt.fraction(data.totals.savingsRateTotal) },
                        ].map(tile => (
                            <Card key={tile.key} withBorder p="sm">
                                <Text size="xs" c="dimmed" fw={600} tt="uppercase">
                                    {tile.label}
                                </Text>
                                <Text fw={700} fz="lg" c={tile.color}>
                                    {tile.value}
                                </Text>
                            </Card>
                        ))}
                    </SimpleGrid>

                    <Card withBorder component="section" aria-labelledby="cash-flow-title">
                        <Title order={2} size="h4" id="cash-flow-title" mb="xs">
                            {t('reports.incomeVsExpense')}
                        </Title>
                        <IncomeExpenseChart cashFlow={data} fmt={fmt} />
                        <Title order={3} size="h5" mt="md" mb="xs">
                            {t('reports.savingsRate')}
                        </Title>
                        <SavingsRateChart cashFlow={data} fmt={fmt} />
                        <Text size="xs" c="dimmed" mt="xs">
                            {t('reports.countedNote')}
                        </Text>
                    </Card>

                    <Card withBorder component="section" aria-labelledby="pivot-title">
                        <Group justify="space-between" mb="xs" wrap="wrap">
                            <Title order={2} size="h4" id="pivot-title">
                                {t('reports.pivot')}
                            </Title>
                            <Text size="xs" c="dimmed">
                                {t('reports.amountsInEur')}
                            </Text>
                        </Group>
                        <Pivot cashFlow={data} fmt={fmt} />
                    </Card>

                    <Box>
                        <Title order={2} size="h4" mb="sm">
                            {t('reports.top', {
                                period: mode === 'year' ? year : `${fmt.month(data.months[0])} – ${fmt.month(data.months[data.months.length - 1])}`,
                            })}
                        </Title>
                        <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="md">
                            <TopList
                                title={t('reports.topIncome')}
                                rows={topIncome}
                                total={data.totals.incomeTotal}
                                color={SERIES_COLOR.income}
                                fmt={fmt}
                            />
                            <TopList
                                title={t('reports.topExpense')}
                                rows={topExpense}
                                total={data.totals.expenseTotal}
                                color={SERIES_COLOR.expense}
                                fmt={fmt}
                            />
                        </SimpleGrid>
                    </Box>
                </Stack>
            )}
        </>
    );
}
