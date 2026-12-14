import { useDashboardData } from '../../../context/dashboardData';
import { Allocation, PerformanceCard } from '../parts/Allocation';
import { InvestmentsTile, LiquidityTile, NetWorthCard, OtherAssetsTile } from '../parts/Headline';

// Adapters: each reads the shared dashboard data and renders a component that takes it as props.

export function NetWorthWidget() {
    return <NetWorthCard netWorth={useDashboardData().netWorth} />;
}

export function LiquidityWidget() {
    return <LiquidityTile netWorth={useDashboardData().netWorth} />;
}

export function InvestmentsWidget() {
    return <InvestmentsTile netWorth={useDashboardData().netWorth} />;
}

export function OtherAssetsWidget() {
    return <OtherAssetsTile netWorth={useDashboardData().netWorth} />;
}

export function AllocationWidget() {
    return <Allocation netWorth={useDashboardData().netWorth} />;
}

export function PerformanceWidget() {
    return <PerformanceCard performance={useDashboardData().performance} />;
}
