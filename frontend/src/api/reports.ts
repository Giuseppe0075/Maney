import { api, queryString } from './client';
import type { ExposureReport, PortfolioHistory, PortfolioPeriod } from '../types/analysis';
import { portfolioHistoryQuery } from '../utils/analysis';
import type { CashFlow, NetWorth, NetWorthHistory, Performance, YearMonth } from '../types/reports';

export const reportsApi = {
    /** Current net worth; triggers the same on-demand price refresh as `/holdings`. */
    netWorth: () => api.get<NetWorth>('/reports/net-worth'),
    /** Month-end net worth; without `from`, since the first posting or trade; without `to`, up to this month. */
    netWorthHistory: (from?: YearMonth, to?: YearMonth) =>
        api.get<NetWorthHistory>(`/reports/net-worth/history${queryString({ from, to })}`),
    /** Income and expenses per month and category; at most 120 months. */
    /** Income and expenses, of one account when `accountId` is given. */
    cashFlow: (from?: YearMonth, to?: YearMonth, accountId?: number | null) =>
        api.get<CashFlow>(`/reports/cash-flow${queryString({ from, to, accountId })}`),
    /** Investment performance; triggers the on-demand price refresh. */
    performance: () => api.get<Performance>('/reports/performance'),
    /** Open positions today split by country, region, sector and currency. */
    exposure: () => api.get<ExposureReport>('/reports/exposure'),
    /** Value and invested amount of the investments: intraday for 1D, else daily (weekly past 400 days). */
    portfolioHistory: (period: PortfolioPeriod) =>
        api.get<PortfolioHistory>(`/reports/portfolio-history${queryString(portfolioHistoryQuery(period))}`),
};
