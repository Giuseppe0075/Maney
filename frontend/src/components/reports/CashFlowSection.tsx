import { Fragment, useCallback, useState } from 'react';
import {
    ActionIcon,
    Box,
    Button,
    Card,
    CloseButton,
    Collapse,
    Group,
    SegmentedControl,
    SimpleGrid,
    Stack,
    Table,
    Text,
    Title,
} from '@mantine/core';
import { useDisclosure, useLocalStorage } from '@mantine/hooks';
import { LineChart } from '@mantine/charts';
import { IconChartBar, IconChevronDown, IconChevronLeft, IconChevronRight } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { reportsApi } from '../../api/reports';
import { transactionsApi } from '../../api/transactions';
import { ChartTooltipCard } from '../charts/ChartParts';
import {
    CHART_CHROME,
    CHART_MOTION,
    LINE_CHART_MARGIN,
    NUMERIC_CELL,
    SERIES_COLOR,
    STICKY_CELL,
} from '../charts/style';
import { CategoryBreakdown } from './CategoryRing';
import { IncomeExpenseChart } from './IncomeExpenseChart';
import { MonthBars } from './MonthBars';
import { CountUp } from '../CountUp';
import { Empty, ErrorAlert, LoadingState } from '../states';
import { useData } from '../../context/data';
import { useLoad } from '../../hooks/useLoad';
import { useMonthAxis } from '../../hooks/useMonthAxis';
import type { CashFlow, CashFlowCategory, CashFlowSubcategory } from '../../types/reports';
import { addMonths, gainColor, monthOf, today, useFormat, type Formatters } from '../../utils/format';
import { savingsRateAxis, type CashFlowSide } from '../../utils/reports';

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

// A blocked arrow is just grey: Mantine's disabled background would look like a button still.
const NO_BACKGROUND = { backgroundColor: 'transparent' };

/** "‹ 2026 ›" or "‹ dicembre 2026 ›": the period in the middle, an arrow on each side, grey where there is nothing more. */
function Stepper({
    label,
    width,
    canPrevious,
    canNext,
    onPrevious,
    onNext,
    previousLabel,
    nextLabel,
}: {
    label: string;
    width: number;
    canPrevious: boolean;
    canNext: boolean;
    onPrevious: () => void;
    onNext: () => void;
    previousLabel: string;
    nextLabel: string;
}) {
    return (
        <Group gap={4} wrap="nowrap">
            <ActionIcon
                variant="subtle"
                color="gray"
                size="lg"
                disabled={!canPrevious}
                style={canPrevious ? undefined : NO_BACKGROUND}
                onClick={onPrevious}
                aria-label={previousLabel}
            >
                <IconChevronLeft size={20} />
            </ActionIcon>
            <Text fw={700} fz="xl" w={width} ta="center" tt="capitalize" style={{ ...NUMERIC_CELL, whiteSpace: 'nowrap' }} aria-live="polite">
                {label}
            </Text>
            <ActionIcon
                variant="subtle"
                color="gray"
                size="lg"
                disabled={!canNext}
                style={canNext ? undefined : NO_BACKGROUND}
                onClick={onNext}
                aria-label={nextLabel}
            >
                <IconChevronRight size={20} />
            </ActionIcon>
        </Group>
    );
}

type View = 'year' | 'month';

/** The first visit on a phone shows a month (twelve bars are cramped there), elsewhere a year; then the last choice. */
function defaultView(): View {
    return typeof window !== 'undefined' && window.matchMedia?.('(max-width: 48em)').matches ? 'month' : 'year';
}

/**
 * Income and expenses on the Liquidity page, a calendar year or a month at a time. A year: totals, monthly bars, savings
 * rate, and the categories of the year or of the month picked on the bars (a ring, with the E/U pivot table folded under
 * it). A month: its totals, and its two bars beside the ring. Periods before the first transaction (of the chosen
 * account) can't be chosen.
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
    const firstMonth = first.data !== null && first.data < current ? first.data : current;
    const firstYear = Number(firstMonth.slice(0, 4));

    const [view, setView] = useLocalStorage<View>({ key: 'maney.liquidity.view', defaultValue: defaultView(), getInitialValueInEffect: false });
    const [pickedViewMonth, setPickedViewMonth] = useState(current);
    // Another account can start later than the period shown: never show one before its first transaction.
    const viewMonth = pickedViewMonth < firstMonth ? firstMonth : pickedViewMonth > current ? current : pickedViewMonth;
    const year = view === 'month' ? Number(viewMonth.slice(0, 4)) : Math.min(thisYear, Math.max(picked, firstYear));
    const [side, setSide] = useState<CashFlowSide>('expense');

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

    // The month picked on the bars; one of another year (or account) no longer counts.
    const [pickedMonth, setPickedMonth] = useState<string | null>(null);
    const month = pickedMonth !== null && data?.months.includes(pickedMonth) ? pickedMonth : null;
    const [tableOpen, table] = useDisclosure(false);
    const empty = data !== null && data.categories.length === 0;
    // The month on screen in the month view. Another year's month is missing until that year loads: meanwhile the last
    // month stays (dimmed), so the ring and the bars glide to the new one instead of being drawn again from nothing.
    const index = view === 'month' && data ? data.months.indexOf(viewMonth) : -1;
    const [lastShown, setLastShown] = useState<{ cashFlow: CashFlow; month: string } | null>(null);
    if (data && index >= 0 && (lastShown?.cashFlow !== data || lastShown.month !== viewMonth)) {
        setLastShown({ cashFlow: data, month: viewMonth });
    }
    const shown = data && index >= 0 ? { cashFlow: data, month: viewMonth } : view === 'month' ? lastShown : null;
    const shownIndex = shown ? shown.cashFlow.months.indexOf(shown.month) : -1;

    const changeView = (next: View) => {
        if (next === view) return;
        if (next === 'month') setPickedViewMonth(month ?? (year === thisYear ? current : `${year}-12`));
        else {
            setPicked(Number(viewMonth.slice(0, 4)));
            setPickedMonth(null);
        }
        setView(next);
    };
    const monthLabel = (yearMonth: string) => `${fmt.monthName(Number(yearMonth.slice(5, 7)))} ${yearMonth.slice(0, 4)}`;
    const totals = data && (view === 'year' || shown)
        ? view === 'year' || !shown
            ? {
                  income: data.totals.incomeTotal,
                  expense: data.totals.expenseTotal,
                  net: data.totals.netTotal,
                  rate: data.totals.savingsRateTotal,
              }
            : {
                  income: shown.cashFlow.totals.income[shownIndex],
                  expense: shown.cashFlow.totals.expense[shownIndex],
                  net: shown.cashFlow.totals.net[shownIndex],
                  rate: shown.cashFlow.totals.savingsRate[shownIndex],
              }
        : null;

    return (
        <Box component="section" aria-labelledby="income-expense-title">
            {/* The year changes everything below, not just the chart: it sits with the section's title. */}
            <Group justify="space-between" align="center" mb="sm" gap="xs">
                <Title order={2} size="h3" id="income-expense-title">
                    {t('liquidity.incomeExpense')}
                </Title>
                <Group gap="xs" wrap="nowrap">
                    <SegmentedControl
                        size="xs"
                        value={view}
                        onChange={value => changeView(value as View)}
                        data={[
                            { value: 'year', label: t('liquidity.view.year') },
                            { value: 'month', label: t('liquidity.view.month') },
                        ]}
                        aria-label={t('liquidity.view.label')}
                    />
                    {view === 'year' ? (
                        <Stepper
                            label={String(year)}
                            width={64}
                            canPrevious={year > firstYear}
                            canNext={year < thisYear}
                            onPrevious={() => setPicked(year - 1)}
                            onNext={() => setPicked(year + 1)}
                            previousLabel={t('liquidity.year.previous')}
                            nextLabel={t('liquidity.year.next')}
                        />
                    ) : (
                        <Stepper
                            label={monthLabel(viewMonth)}
                            width={150}
                            canPrevious={viewMonth > firstMonth}
                            canNext={viewMonth < current}
                            onPrevious={() => setPickedViewMonth(addMonths(viewMonth, -1))}
                            onNext={() => setPickedViewMonth(addMonths(viewMonth, 1))}
                            previousLabel={t('liquidity.month.previous')}
                            nextLabel={t('liquidity.month.next')}
                        />
                    )}
                </Group>
            </Group>
            {first.error && <ErrorAlert message={first.error} onRetry={first.reload} />}
            {cashFlow.error && <ErrorAlert message={cashFlow.error} onRetry={cashFlow.reload} />}
            {!data || !totals ? (
                !cashFlow.error && <LoadingState />
            ) : (
                <Stack gap="md" aria-busy={dimmed} style={{ opacity: dimmed ? 0.6 : 1, transition: 'opacity 150ms' }}>
                    <SimpleGrid cols={{ base: 2, sm: 4 }} spacing="sm">
                        {[
                            { key: 'in', label: t('reports.income'), value: totals.income, format: fmt.money },
                            { key: 'out', label: t('reports.expense'), value: -totals.expense, format: fmt.money },
                            {
                                key: 'net',
                                label: t('reports.net'),
                                value: totals.net,
                                format: fmt.signedMoney,
                                color: gainColor(totals.net),
                            },
                            {
                                key: 'rate',
                                label: t('reports.savingsRate'),
                                value: totals.rate,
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

                    {view === 'year' && (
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
                                    <IncomeExpenseChart cashFlow={data} selectedMonth={month} onSelectMonth={setPickedMonth} />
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
                    )}

                    {view === 'month' && empty && (
                        <Empty
                            title={t('reports.empty')}
                            description={t('liquidity.year.empty', { year })}
                            icon={<IconChartBar size={32} stroke={1.5} />}
                        />
                    )}

                    {!empty && (
                        <>
                            <Card withBorder component="section" aria-labelledby="categories-title">
                                <Group justify="space-between" align="center" mb="sm" gap="xs" wrap="nowrap">
                                    <div>
                                        <Title order={3} size="h4" id="categories-title">
                                            {t('liquidity.categories.title')}
                                        </Title>
                                        <Text size="sm" c="dimmed" tt={view === 'month' ? 'capitalize' : undefined}>
                                            {view === 'month'
                                                ? monthLabel(viewMonth)
                                                : month
                                                  ? fmt.month(month)
                                                  : t('liquidity.categories.wholeYear', { year })}
                                        </Text>
                                    </div>
                                    {view === 'year' && month && (
                                        <CloseButton
                                            onClick={() => setPickedMonth(null)}
                                            aria-label={t('liquidity.categories.backToYear')}
                                            title={t('liquidity.categories.backToYear')}
                                        />
                                    )}
                                </Group>
                                {view === 'year' && !month && (
                                    <Text size="xs" c="dimmed" mb="sm">
                                        {t('liquidity.categories.pickMonth')}
                                    </Text>
                                )}
                                {view === 'month' ? (
                                    <CategoryBreakdown
                                        cashFlow={shown?.cashFlow ?? data}
                                        month={shown?.month ?? viewMonth}
                                        side={side}
                                        onSideChange={setSide}
                                        aside={<MonthBars income={totals.income} expense={-totals.expense} side={side} onSideChange={setSide} />}
                                    />
                                ) : (
                                    <CategoryBreakdown cashFlow={data} month={month} side={side} onSideChange={setSide} />
                                )}
                                {view === 'year' && (
                                    <>
                                        <Button
                                            variant="subtle"
                                            size="compact-sm"
                                            color="gray"
                                            mt="md"
                                            onClick={table.toggle}
                                            aria-expanded={tableOpen}
                                            style={{ alignSelf: 'flex-start' }}
                                        >
                                            {t(tableOpen ? 'liquidity.categories.hideTable' : 'liquidity.categories.showTable')}
                                        </Button>
                                        <Collapse expanded={tableOpen}>
                                            <Group justify="flex-end" mt="xs">
                                                <Text size="xs" c="dimmed">
                                                    {t('reports.amountsInEur')}
                                                </Text>
                                            </Group>
                                            <Pivot cashFlow={data} fmt={fmt} />
                                        </Collapse>
                                    </>
                                )}
                            </Card>
                        </>
                    )}
                </Stack>
            )}
        </Box>
    );
}
