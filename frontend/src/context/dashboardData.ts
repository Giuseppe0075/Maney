import { createContext, useContext } from 'react';
import type { Loaded } from '../hooks/useLoad';
import type { Polled } from '../hooks/usePolledLoad';
import type { ExposureReport } from '../types/analysis';
import type { NetWorth, NetWorthHistory, Performance } from '../types/reports';

/**
 * The sources several dashboard widgets share, loaded once by DashboardDataProvider. Net worth and performance are
 * polled every 60 s while the page is visible; `history` is null unless the layout has a history widget, `exposure`
 * unless it has a breakdown widget.
 */
export interface DashboardData {
    /** Changes when transactions, trades or accounts change (`useData().version`). */
    version: number;
    netWorth: Polled<NetWorth>;
    performance: Polled<Performance>;
    history: Loaded<NetWorthHistory> | null;
    exposure: Loaded<ExposureReport> | null;
}

export const DashboardDataContext = createContext<DashboardData | undefined>(undefined);

export function useDashboardData(): DashboardData {
    const value = useContext(DashboardDataContext);
    if (!value) throw new Error('useDashboardData must be used inside DashboardDataProvider');
    return value;
}
