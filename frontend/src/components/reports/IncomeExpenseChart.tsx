import { BarChart } from '@mantine/charts';
import { useTranslation } from 'react-i18next';
import { useMonthAxis } from '../../hooks/useMonthAxis';
import type { CashFlow } from '../../types/reports';
import { useFormat } from '../../utils/format';
import { ChartTooltipCard } from '../charts/ChartParts';
import { CHART_CHROME, CHART_MOTION, MAX_BAR_WIDTH, moneyAxis, SERIES_COLOR } from '../charts/style';

/** Income against expenses, one pair of bars per month; `height` defaults to the Reports page's. */
export function IncomeExpenseChart({ cashFlow, height = 260 }: { cashFlow: CashFlow; height?: number }) {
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
                barProps={{ radius: [4, 4, 0, 0], ...CHART_MOTION }}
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
