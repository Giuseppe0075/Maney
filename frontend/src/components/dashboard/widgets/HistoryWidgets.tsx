import { useDashboardData } from '../../../context/dashboardData';
import { MonthTableCard, NetWorthHistoryCard } from '../parts/History';

export function NetWorthHistoryWidget() {
    const { history, netWorth } = useDashboardData();
    return <NetWorthHistoryCard history={history} hasOtherAssets={(netWorth.data?.otherAssets.items.length ?? 0) > 0} />;
}

export function MonthTableWidget() {
    return <MonthTableCard history={useDashboardData().history} />;
}
