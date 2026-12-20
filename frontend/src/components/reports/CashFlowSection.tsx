import { Fragment, useCallback, useMemo, useState } from 'react';
import {
    ActionIcon,
    Box,
    Card,
    Group,
    SimpleGrid,
    Stack,
    Table,
    Text,
    Title,
} from '@mantine/core';
import { LineChart } from '@mantine/charts';
import { IconChartBar, IconChevronDown, IconChevronLeft, IconChevronRight } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { reportsApi } from '../../api/reports';
import { transactionsApi } from '../../api/transactions';
import { ChartTooltipCard, MeterBar } from '../charts/ChartParts';
import {
    CHART_CHROME,
    CHART_MOTION,
    LINE_CHART_MARGIN,
    NUMERIC_CELL,
    SERIES_COLOR,
    STICKY_CELL,
} from '../charts/style';
import { IncomeExpenseChart } from './IncomeExpenseChart';
import { CountUp } from '../CountUp';
import { Empty, ErrorAlert, LoadingState } from '../states';
import { useData } from '../../context/data';
import { useLoad } from '../../hooks/useLoad';
import { useMonthAxis } from '../../hooks/useMonthAxis';
import type { CashFlow, CashFlowCategory, CashFlowSubcategory } from '../../types/reports';
import { gainColor, monthOf, today, useFormat, type Formatters } from '../../utils/format';
import { savingsRateAxis, topCategories } from '../../utils/reports';

const TOP_COUNT = 6;

/** The month of the user's oldest transaction (the list is newest first), or null without transactions. */
async function firstTransactionMonth(accountId: number | null): Promise<string | null> {
    const filter = accountId === null ? {} : { accountId };
    const newest = await transactionsApi.list({ ...filter, size: 1 });
    if (newest.totalItems === 0) return null;
    const oldest = await transactionsApi.list({ ...filter, size: 1, page: newest.totalItems - 1 });
    return oldest.items[0] ? monthOf(oldest.items[0].date) : null;
}

function categoryLabel(row: { name: string | null; emoji: string | null }, fallback: string) {
    return `${row.emoji ? `${row.emoji} ` : ''}${row.name ?? fallback}`;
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
                lineProps={CHART_MOTION}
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
            <Title order={4} size="h5" mb="sm">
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
                                        <Text size="xs" c="dimmed">
                                            {fmt.money(value)}
                                        </Text>
                                        <Text size="sm" fw={600} w={52} ta="right">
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

// A blocked arrow is just grey: Mantine's disabled background would look like a button still.
const NO_BACKGROUND = { backgroundColor: 'transparent' };

/** "‹ 2026 ›": the year in the middle, an arrow on each side, greyed out where there is nothing more to see. */
function YearStepper({ year, min, max, onChange }: { year: number; min: number; max: number; onChange: (year: number) => void }) {
    const { t } = useTranslation();
    return (
        <Group gap={4} wrap="nowrap">
            <ActionIcon
                variant="subtle"
                color="gray"
                size="lg"
                disabled={year <= min}
                style={year <= min ? NO_BACKGROUND : undefined}
                onClick={() => onChange(year - 1)}
                aria-label={t('liquidity.year.previous')}
            >
                <IconChevronLeft size={20} />
            </ActionIcon>
            <Text fw={700} fz="xl" w={64} ta="center" style={NUMERIC_CELL} aria-live="polite">
                {year}
            </Text>
            <ActionIcon
                variant="subtle"
                color="gray"
                size="lg"
                disabled={year >= max}
                style={year >= max ? NO_BACKGROUND : undefined}
                onClick={() => onChange(year + 1)}
                aria-label={t('liquidity.year.next')}
            >
                <IconChevronRight size={20} />
            </ActionIcon>
        </Group>
    );
}

/**
 * Income and expenses on the Liquidity page, one calendar year at a time: totals, monthly bars, savings rate, the E/U
 * pivot and the top categories. Years before the first transaction (of the chosen account) can't be chosen.
 */
export function CashFlowSection({ accountId }: { accountId: number | null }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { version } = useData();
    const [current] = useState(() => monthOf(today()));
    const thisYear = Number(current.slice(0, 4));
    const [picked, setPicked] = useState(thisYear);

    // Only for the oldest year that can be chosen. `version` (bumped when transactions change) only triggers a reload.
    const firstLoader = useCallback(() => {
        void version;
        return firstTransactionMonth(accountId);
    }, [version, accountId]);
    const first = useLoad(firstLoader);
    const firstYear = Math.min(thisYear, Number((first.data ?? current).slice(0, 4)));
    // Another account can start later than the year shown: never show a year before its first transaction.
    const year = Math.min(thisYear, Math.max(picked, firstYear));

    const from = `${year}-01`;
    const to = `${year}-12` < current ? `${year}-12` : current;
    const loader = useCallback(() => {
        void version; // reload trigger, as above
        return reportsApi.cashFlow(from, to, accountId);
    }, [from, to, version, accountId]);
    const cashFlow = useLoad(loader);
    // useLoad keeps the last answer: after a change it belongs to the old year (or account) until the new one arrives.
    const answered = cashFlow.data;
    const matches = answered !== null && answered.months[0] === from && answered.months[answered.months.length - 1] === to;
    // Old data stays (dimmed) while the new year loads, but not under an error: it would pass for the new year.
    const data = matches || (answered !== null && cashFlow.error === null) ? answered : null;
    const dimmed = cashFlow.loading || !matches;

    const topIncome = useMemo(() => topCategories(data?.categories ?? [], 'income', TOP_COUNT), [data]);
    const topExpense = useMemo(() => topCategories(data?.categories ?? [], 'expense', TOP_COUNT), [data]);
    const empty = data !== null && data.categories.length === 0;

    return (
        <Box component="section" aria-labelledby="income-expense-title">
            {/* The year changes everything below, not just the chart: it sits with the section's title. */}
            <Group justify="space-between" align="center" mb="sm" gap="xs">
                <Title order={2} size="h3" id="income-expense-title">
                    {t('liquidity.incomeExpense')}
                </Title>
                <YearStepper year={year} min={firstYear} max={thisYear} onChange={setPicked} />
            </Group>
            {first.error && <ErrorAlert message={first.error} onRetry={first.reload} />}
            {cashFlow.error && <ErrorAlert message={cashFlow.error} onRetry={cashFlow.reload} />}
            {!data ? (
                !cashFlow.error && <LoadingState />
            ) : (
                <Stack gap="md" aria-busy={dimmed} style={{ opacity: dimmed ? 0.6 : 1, transition: 'opacity 150ms' }}>
                    <SimpleGrid cols={{ base: 2, sm: 4 }} spacing="sm">
                        {[
                            { key: 'in', label: t('reports.income'), value: data.totals.incomeTotal, format: fmt.money },
                            { key: 'out', label: t('reports.expense'), value: -data.totals.expenseTotal, format: fmt.money },
                            {
                                key: 'net',
                                label: t('reports.net'),
                                value: data.totals.netTotal,
                                format: fmt.signedMoney,
                                color: gainColor(data.totals.netTotal),
                            },
                            {
                                key: 'rate',
                                label: t('reports.savingsRate'),
                                value: data.totals.savingsRateTotal,
                                format: (value: number | null) => fmt.fraction(value),
                                amount: false,
                            },
                        ].map(tile => (
                            <Card key={tile.key} withBorder p="sm">
                                <Text size="xs" c="dimmed" fw={600} tt="uppercase">
                                    {tile.label}
                                </Text>
                                <Text fw={700} fz="lg" c={tile.color}>
                                    <CountUp value={tile.value} format={tile.format} amount={tile.amount} />
                                </Text>
                            </Card>
                        ))}
                    </SimpleGrid>

                    <Card withBorder component="section" aria-labelledby="cash-flow-title">
                        <Title order={3} size="h4" id="cash-flow-title" mb="xs">
                            {t('reports.incomeVsExpense')}
                        </Title>
                        {empty ? (
                            <Empty
                                title={t('reports.empty')}
                                description={t('liquidity.year.empty', { year })}
                                icon={<IconChartBar size={32} stroke={1.5} />}
                            />
                        ) : (
                            <>
                                <IncomeExpenseChart cashFlow={data} />
                                <Title order={3} size="h5" mt="md" mb="xs">
                                    {t('reports.savingsRate')}
                                </Title>
                                <SavingsRateChart cashFlow={data} fmt={fmt} />
                                <Text size="xs" c="dimmed" mt="xs">
                                    {t('reports.countedNote')}
                                </Text>
                            </>
                        )}
                    </Card>

                    {!empty && (
                        <>
                            <Card withBorder component="section" aria-labelledby="pivot-title">
                                <Group justify="space-between" mb="xs" wrap="wrap">
                                    <Title order={3} size="h4" id="pivot-title">
                                        {t('reports.pivot')}
                                    </Title>
                                    <Text size="xs" c="dimmed">
                                        {t('reports.amountsInEur')}
                                    </Text>
                                </Group>
                                <Pivot cashFlow={data} fmt={fmt} />
                            </Card>

                            <Box>
                                <Title order={3} size="h4" mb="sm">
                                    {t('reports.top', { period: String(year) })}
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
                        </>
                    )}
                </Stack>
            )}
        </Box>
    );
}
