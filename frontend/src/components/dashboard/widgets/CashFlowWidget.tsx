import { useCallback, useState } from 'react';
import { Stack } from '@mantine/core';
import { IconChartBar } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { reportsApi } from '../../../api/reports';
import { useDashboardData } from '../../../context/dashboardData';
import { useLoad } from '../../../hooks/useLoad';
import { addMonths, monthOf, today, useFormat } from '../../../utils/format';
import { PATHS } from '../../layout/nav';
import { IncomeExpenseChart } from '../../reports/IncomeExpenseChart';
import { ChartArea, SectionCard } from '../../SectionCard';
import { Empty, ErrorAlert, LoadingState } from '../../states';

const MONTHS = 12;

/** Income against expenses over the last 12 months, this one included. */
export function CashFlowWidget() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { version } = useDashboardData();
    const [current] = useState(() => monthOf(today()));
    const loader = useCallback(() => {
        void version; // transactions changed: load again
        return reportsApi.cashFlow(addMonths(current, 1 - MONTHS), current);
    }, [current, version]);
    const cashFlow = useLoad(loader);
    const data = cashFlow.data;

    return (
        <SectionCard title={t('dashboard.widgets.cashFlow.title')} link={{ to: PATHS.liquidity, label: t('dashboard.widgets.cashFlow.link') }}>
            {cashFlow.error && <ErrorAlert message={cashFlow.error} onRetry={cashFlow.reload} />}
            {!data ? (
                !cashFlow.error && <LoadingState />
            ) : data.categories.length === 0 ? (
                <Empty
                    title={t('reports.empty')}
                    description={t('reports.emptyHint', { from: fmt.month(data.months[0] ?? current), to: fmt.month(current) })}
                    icon={<IconChartBar size={32} stroke={1.5} />}
                />
            ) : (
                <Stack style={{ flex: 1, minHeight: 0 }}>
                    <ChartArea height={260}>{height => <IncomeExpenseChart cashFlow={data} height={height} />}</ChartArea>
                </Stack>
            )}
        </SectionCard>
    );
}
