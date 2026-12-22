import { useMemo } from 'react';
import { keepPreviousData, useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/react-query';
import { accountsApi } from '../api/accounts';
import { allocationApi } from '../api/allocation';
import { bankImportsApi } from '../api/bankImports';
import { bankMappingsApi } from '../api/bankMappings';
import { budgetsApi } from '../api/budgets';
import { categoriesApi } from '../api/categories';
import { categoryRulesApi } from '../api/categoryRules';
import { instrumentsApi } from '../api/instruments';
import { portfolioApi } from '../api/portfolio';
import { recurringApi } from '../api/recurring';
import { reportsApi } from '../api/reports';
import { tagsApi } from '../api/tags';
import { holdingsApi, tradesApi } from '../api/trades';
import { transactionsApi } from '../api/transactions';
import type { PortfolioPeriod } from '../types/analysis';
import { MAX_TRANSACTION_PAGE_SIZE, type PageResponse, type TransactionFilter } from '../types/ledger';
import type { DueResponse } from '../types/planning';
import type { YearMonth } from '../types/reports';
import { indexCategories, rollUpUsage } from '../utils/categories';
import { mergeAutoPosted } from '../utils/planning';
import { trimLeadingEmptyMonths } from '../utils/reports';
import { addMonths, monthOf, today } from '../utils/format';

/** How often figures that carry live prices are read again while the tab is visible: it is what makes the server refresh them. */
const LIVE = { refetchInterval: 60_000, refetchOnWindowFocus: 'always' } as const;

/** Call after any write. */
export function useChanged(): () => Promise<void> {
    const client = useQueryClient();
    return () => client.invalidateQueries();
}

export const useAccounts = () => useQuery({ queryKey: ['accounts'], queryFn: accountsApi.list });
export const useCategories = () => useQuery({ queryKey: ['categories'], queryFn: categoriesApi.list });
export const useTags = () => useQuery({ queryKey: ['tags'], queryFn: tagsApi.list });
export const useNetWorth = () => useQuery({ queryKey: ['netWorth'], queryFn: reportsApi.netWorth, ...LIVE });
export const useHistory = () => useQuery({ queryKey: ['history'], queryFn: () => reportsApi.netWorthHistory() });
export const usePerformance = () => useQuery({ queryKey: ['performance'], queryFn: reportsApi.performance, ...LIVE });
export const useExposure = () => useQuery({ queryKey: ['exposure'], queryFn: reportsApi.exposure });
export const useHoldings = () => useQuery({ queryKey: ['holdings'], queryFn: () => holdingsApi.get(true), ...LIVE });
export const useInstruments = () => useQuery({ queryKey: ['instruments'], queryFn: instrumentsApi.list });
export const useRules = () => useQuery({ queryKey: ['rules'], queryFn: categoryRulesApi.list });
export const useMappings = () => useQuery({ queryKey: ['mappings'], queryFn: bankMappingsApi.list });
export const useImports = () => useQuery({ queryKey: ['imports'], queryFn: bankImportsApi.list });
export const useRecurring = () => useQuery({ queryKey: ['recurring'], queryFn: recurringApi.list });

/**
 * What is due, after the server has recorded the automatic ones. It tells what it recorded only once, so the earlier
 * answers of this visit are kept with the new one.
 */
export function useDue() {
    const client = useQueryClient();
    return useQuery({
        queryKey: ['due'],
        queryFn: async () => {
            const seen = client.getQueryData<DueResponse>(['due'])?.autoPosted ?? [];
            const response = await recurringApi.due();
            return { ...response, autoPosted: mergeAutoPosted(seen, response.autoPosted) };
        },
    });
}

/** What waits for the user's decision: recurring entries due and bank statements under review. */
export function useWaiting() {
    const { data: due } = useDue();
    const { data: imports } = useImports();
    const review = (imports ?? []).filter(i => i.status === 'REVIEW');
    return { due: due?.due ?? [], autoPosted: due?.autoPosted ?? [], imports: review, count: (due?.due.length ?? 0) + review.length };
}
export const useBudgets = () => useQuery({ queryKey: ['budgets'], queryFn: budgetsApi.list });
export const useAssets = () => useQuery({ queryKey: ['assets'], queryFn: portfolioApi.get });
export const useTargets = () => useQuery({ queryKey: ['targets'], queryFn: allocationApi.targets });

export const useBudgetProgress = (month: YearMonth) =>
    useQuery({ queryKey: ['budgetProgress', month], queryFn: () => budgetsApi.progress(month), placeholderData: keepPreviousData });

export const useAllocation = (amount: number | null) =>
    useQuery({ queryKey: ['allocation', amount], queryFn: () => allocationApi.get(amount), placeholderData: keepPreviousData });

export const usePortfolioHistory = (period: PortfolioPeriod) =>
    useQuery({
        queryKey: ['portfolioHistory', period],
        queryFn: () => reportsApi.portfolioHistory(period),
        placeholderData: keepPreviousData,
        ...LIVE,
    });

/** The API gives at most this many months of cash flow at once: ten years, enough to load them all and slice here. */
const CASH_FLOW_MONTHS = 120;

/** Every month of income and expenses up to now, from the first with a movement; of one account when given. */
export const useCashFlow = (accountId: number | null = null) =>
    useQuery({
        queryKey: ['cashFlow', accountId],
        queryFn: async () => {
            const now = monthOf(today());
            return trimLeadingEmptyMonths(await reportsApi.cashFlow(addMonths(now, 1 - CASH_FLOW_MONTHS), now, accountId));
        },
        placeholderData: keepPreviousData,
    });

async function everyPage<T>(load: (page: number) => Promise<PageResponse<T>>): Promise<T[]> {
    const first = await load(0);
    const rest = await Promise.all(Array.from({ length: Math.max(0, first.totalPages - 1) }, (_, i) => load(i + 1)));
    return [first, ...rest].flatMap(page => page.items);
}

/** Every expense and income between two dates (for figures by day; lists use {@link useMovements}). */
export const useAllMovements = (from: string, to: string, accountId: number | null = null) =>
    useQuery({
        queryKey: ['allMovements', from, to, accountId],
        queryFn: () =>
            everyPage(page => transactionsApi.list({ from, to, accountId: accountId ?? undefined, page, size: MAX_TRANSACTION_PAGE_SIZE })),
        placeholderData: keepPreviousData,
    });

export const useAllTrades = () =>
    useQuery({ queryKey: ['trades'], queryFn: () => everyPage(page => tradesApi.list({ page, size: MAX_TRANSACTION_PAGE_SIZE })) });

const MOVEMENTS_PAGE = 60;

/** Movements newest first, a page at a time. */
export const useMovements = (filter: TransactionFilter) =>
    useInfiniteQuery({
        queryKey: ['movements', filter],
        queryFn: ({ pageParam }) => transactionsApi.list({ ...filter, page: pageParam, size: MOVEMENTS_PAGE }),
        initialPageParam: 0,
        getNextPageParam: last => (last.page + 1 < last.totalPages ? last.page + 1 : undefined),
        placeholderData: keepPreviousData,
    });

export function useCategoryIndex() {
    const { data } = useCategories();
    return useMemo(() => indexCategories(data ?? null), [data]);
}

/** Uses of each category in the last 90 days, to offer the usual ones first. */
export function useCategoryUsage(): Record<number, number> {
    const { data: tree } = useCategories();
    const { data: rows } = useQuery({ queryKey: ['categoryUsage'], queryFn: () => categoriesApi.usage(90) });
    return useMemo(() => rollUpUsage(rows ?? [], tree ?? null), [rows, tree]);
}
