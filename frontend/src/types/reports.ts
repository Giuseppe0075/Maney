import type { AccountType, RowIssue } from './ledger';

/**
 * Phase 4 reports (docs/phase-4-reporting.md). Money is EUR with 2 decimals; percentages here are fractions with 4
 * decimals (0.1234 means 12.34%), unlike the Phase 3 holdings, which send percent values.
 */

/** A month as the API writes it: yyyy-MM. */
export type YearMonth = string;

export type AllocationKey =
    | 'LIQUIDITY'
    | 'EQUITY'
    | 'BOND'
    | 'COMMODITY'
    | 'MONEY_MARKET'
    | 'OTHER'
    | 'OTHER_ASSETS';

export interface AccountBalance {
    accountId: number;
    name: string;
    type: AccountType;
    currency: string;
    balance: number;
    /** Null when the account's currency has no exchange rate; then left out of the total. */
    balanceEur: number | null;
}

export interface AllocationEntry {
    key: AllocationKey;
    value: number;
    /** Fraction of the total; null when the total is zero. */
    pct: number | null;
}

/** `GET /reports/net-worth`. */
export interface NetWorth {
    /** Today (Europe/Rome), yyyy-mm-dd. */
    date: string;
    currency: 'EUR';
    lastQuoteAt: string | null;
    /** True while a background price refresh runs. */
    refreshing: boolean;
    total: number;
    totalNetOfTax: number;
    liquidity: { total: number; accounts: AccountBalance[] };
    investments: {
        marketValue: number;
        costBasis: number;
        unrealizedGain: number;
        estimatedTax: number;
        /** Open positions without a price, left out of the totals. */
        missingPrices: number;
    };
    otherAssets: { total: number; items: { id: number; name: string; value: number | null }[] };
    /** Non-zero entries, largest first. */
    allocation: AllocationEntry[];
}

export interface HistoryInstrument {
    instrumentId: number;
    name: string;
    quantity: number;
    /** Null when the position has no price at that date (not summed). */
    value: number | null;
    /** Valued at the user's last trade price, not a market close. */
    estimated: boolean;
}

export interface NetWorthReference {
    liquidity: number;
    investments: number;
    invested: number;
    total: number;
}

/** What was owned at the end of a month. */
export interface MonthEnd {
    month: YearMonth;
    liquidity: number;
    investments: number;
    invested: number;
    total: number;
}

export interface NetWorthMonth extends MonthEnd {
    /** The day it is valued at: the month's last day, or today for the current month. */
    date: string;
    /** The current month, valued at today. */
    partial: boolean;
    gains: number;
    instruments: HistoryInstrument[];
    /** The sheet's own figures for the month, or null when none were imported. */
    reference: NetWorthReference | null;
}

/** `GET /reports/net-worth/history`. */
export interface NetWorthHistory {
    currency: 'EUR';
    /** Oldest first. */
    months: NetWorthMonth[];
    /** The first month that ends with money in an account; before it the liquidity is unknown, not zero. Null without one. */
    accountsFrom: YearMonth | null;
    /** The imported sheet's figures for the months before `accountsFrom`, oldest first. They can overlap `months`. */
    earlier: MonthEnd[];
}

export interface CashFlowSubcategory {
    /** Null: "other", transactions on the parent category itself. */
    categoryId: number | null;
    name: string | null;
    emoji: string | null;
    amounts: number[];
    total: number;
}

/** One side of a category: one with both income and expenses has two rows, never offset against each other. */
export interface CashFlowCategory {
    kind: 'INCOME' | 'EXPENSE';
    /** Null groups the uncategorized transactions. */
    categoryId: number | null;
    name: string | null;
    emoji: string | null;
    /** Signed (income ≥ 0, expenses ≤ 0), aligned with `months`. */
    amounts: number[];
    total: number;
    subcategories: CashFlowSubcategory[];
}

/** `GET /reports/cash-flow`: every per-month list aligns with `months`. */
export interface CashFlow {
    currency: 'EUR';
    months: YearMonth[];
    totals: {
        income: number[];
        /** Negative. */
        expense: number[];
        net: number[];
        /** net / income; null for months without income. */
        savingsRate: (number | null)[];
        incomeTotal: number;
        expenseTotal: number;
        netTotal: number;
        savingsRateTotal: number | null;
    };
    /** Sorted by total ascending: the biggest expenses first. */
    categories: CashFlowCategory[];
}

export const PERIOD_KEYS = ['1D', '1W', '1M', 'YTD', '1Y', 'ALL'] as const;
export type PeriodKey = (typeof PERIOD_KEYS)[number];

export interface PerformancePeriod {
    /** Start of the period (valued at the end of that day). */
    from: string;
    startValue: number;
    /** Null without a quote. */
    endValue: number | null;
    netFlow: number;
    gain: number | null;
    /** Gain over the money put in (start value plus buys), so always the gain's sign; null when nothing was put in. */
    returnOnInvested: number | null;
    /** Modified Dietz; null when the base is not positive. */
    gainPct: number | null;
    /** Time-weighted, cumulative. */
    twr: number | null;
    /** Money-weighted, annualized; null under 30 days or when it doesn't converge. */
    xirr: number | null;
}

export interface InceptionFigures {
    periods: Record<PeriodKey, PerformancePeriod>;
    grossGain: number | null;
    netGain: number | null;
    realizedGain: number;
    realizedTaxes: number;
    estimatedTax: number | null;
    /** Sum of the trades' fees since the first trade; already inside the gains (buys' cost, sells' proceeds). */
    fees: number;
}

export interface InstrumentPerformance extends InceptionFigures {
    instrumentId: number;
    name: string;
    isin: string;
    open: boolean;
}

/** The whole portfolio's figures: on top of an instrument's, the losses left after the estimated tax. */
export interface PerformanceTotal extends InceptionFigures {
    /** Losses that no gain absorbs today; they can offset future gains of ETCs and shares (≥ 0). */
    offsettableLosses: number;
    /** The tax those losses could save at most (≥ 0). */
    lossTaxCredit: number;
}

/** `GET /reports/performance`. */
export interface Performance {
    asOf: string;
    currency: 'EUR';
    refreshing: boolean;
    total: PerformanceTotal;
    instruments: InstrumentPerformance[];
}

/** Report of the "Storico Patrimonio" import (`POST /import/sheet/net-worth`). */
export interface NetWorthImportReport {
    dryRun: boolean;
    /** Month rows read, the skipped current and future months included. */
    months: number;
    firstMonth: YearMonth | null;
    lastMonth: YearMonth | null;
    pricesStored: number;
    /** Months stored. */
    references: number;
    instruments: { column: string; instrumentId: number; name: string }[];
    comparison: {
        month: YearMonth;
        sheetLiquidity: number;
        /** Null when a balance could not be converted to EUR. */
        maneyLiquidity: number | null;
        /** maneyLiquidity − sheetLiquidity. */
        difference: number | null;
    }[];
    errors: RowIssue[];
    warnings: RowIssue[];
}
