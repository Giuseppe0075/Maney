import { BarChart } from '@mantine/charts';
import { Rectangle, type BarShapeProps } from 'recharts';
import { useTranslation } from 'react-i18next';
import { useMonthAxis } from '../../hooks/useMonthAxis';
import type { CashFlow } from '../../types/reports';
import { useFormat } from '../../utils/format';
import { ChartTooltipCard } from '../charts/ChartParts';
import { CHART_CHROME, CHART_MOTION, MAX_BAR_WIDTH, moneyAxis, SERIES_COLOR } from '../charts/style';

/** How much the months that aren't selected fade. */
const UNSELECTED_OPACITY = 0.3;

/**
 * Income against expenses, one pair of bars per month; `height` defaults to the Liquidity page's. With `onSelectMonth`
 * a click (or tap) on a month selects it and the other months fade; another click on it clears the choice.
 */
export function IncomeExpenseChart({
    cashFlow,
    height = 260,
    selectedMonth = null,
    onSelectMonth,
}: {
    cashFlow: CashFlow;
    height?: number;
    selectedMonth?: string | null;
    onSelectMonth?: (month: string | null) => void;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const totals = cashFlow.totals;
    const data = cashFlow.months.map((month, i) => ({
        month,
        label: fmt.monthShort(month),
        income: totals.income[i],
        expense: -totals.expense[i],
    }));
    const { ref: axisRef, xAxisProps: monthAxis } = useMonthAxis(data.map(d => d.label));
    const selectedIndex = selectedMonth === null ? -1 : cashFlow.months.indexOf(selectedMonth);
    const shape = (props: BarShapeProps) => (
        <Rectangle {...props} fillOpacity={selectedIndex < 0 || props.index === selectedIndex ? 1 : UNSELECTED_OPACITY} />
    );
    return (
        <div ref={axisRef}>
            <BarChart
                h={height}
                data={data}
                dataKey="label"
                series={[
                    { name: 'income', label: t('reports.income'), color: SERIES_COLOR.income },
                    { name: 'expense', label: t('reports.expense'), color: SERIES_COLOR.expense },
                ]}
                {...CHART_CHROME}
                maxBarWidth={MAX_BAR_WIDTH}
                barProps={{ radius: [4, 4, 0, 0], ...CHART_MOTION, shape }}
                barChartProps={
                    onSelectMonth && {
                        style: { cursor: 'pointer' },
                        // The whole column of a month answers, not just its bars: easier to hit, small months included.
                        onClick: state => {
                            const index = Number(state.activeIndex);
                            const month = Number.isInteger(index) ? cashFlow.months[index] : undefined;
                            if (month) onSelectMonth(month === selectedMonth ? null : month);
                        },
                    }
                }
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
