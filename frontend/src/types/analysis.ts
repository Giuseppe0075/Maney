import type { AssetClass, ExposureIssuer } from './investments';

/**
 * Phase 7 portfolio analysis (docs/phase-7-analysis.md). Exposure weights are percent values with up to 2 decimals
 * (63.2 means 63.2%); the report's `weight` fields are fractions of its total with 4 decimals, like the Phase 4 reports.
 */

/** The 11 GICS sectors (alphabetical by key, as the backend's enum). */
export const SECTORS = [
    'COMMUNICATION_SERVICES',
    'CONSUMER_DISCRETIONARY',
    'CONSUMER_STAPLES',
    'ENERGY',
    'FINANCIALS',
    'HEALTH_CARE',
    'INDUSTRIALS',
    'INFORMATION_TECHNOLOGY',
    'MATERIALS',
    'REAL_ESTATE',
    'UTILITIES',
] as const;
export type Sector = (typeof SECTORS)[number];

/** Regions derived from the country (MSCI's split), plus OTHER for the "Altro" country slice. */
export const REGIONS = ['NORTH_AMERICA', 'EUROPE', 'JAPAN', 'ASIA_PACIFIC_DEVELOPED', 'EMERGING_MARKETS', 'OTHER'] as const;
export type Region = (typeof REGIONS)[number];

/** One country (ISO 3166-1 alpha-2) or sector weight, in percent (0 < weight ≤ 100, 2 decimals). */
export interface ExposureWeight {
    key: string;
    weight: number;
}

/** The issuer's product page an instrument's weights are read from (docs/exposure-sources.md). */
export interface ExposureSource {
    /** The canonical page, rebuilt by the server from the parts it stores. */
    url: string;
    issuer: ExposureIssuer;
    /** The issuer's date for the weights (yyyy-mm-dd); null if the page gives none. */
    asOf: string | null;
    /** The last attempt to read the page, successful or not. */
    fetchedAt: string | null;
    /** Why the last attempt failed; null when it worked (the weights are then the ones it read). */
    error: string | null;
}

/**
 * `GET /instruments/{id}/exposure` (read-only: the server keeps the weights of shared instruments): lists sorted by
 * weight, descending.
 */
export interface InstrumentExposure {
    instrumentId: number;
    /** When the weights last changed; null if never. */
    updatedAt: string | null;
    countries: ExposureWeight[];
    sectors: ExposureWeight[];
    /** The issuer's page the weights are read from; null without one. */
    source: ExposureSource | null;
    /** Where each list comes from; null when it is empty (docs/exposure-sources.md, "Gaps"). */
    countriesOrigin: ExposureOrigin | null;
    sectorsOrigin: ExposureOrigin | null;
    /** The fund's justETF profile, when a list comes from there or the fund is read from justETF automatically. */
    justEtfUrl: string | null;
    /** The automatic reads from justETF by ISIN: non-null exactly when unlinked and an equity or bond fund. */
    automatic: ExposureAutomatic | null;
}

/**
 * How an unlinked equity or bond fund is read from its justETF profile, by ISIN, every 30 days (docs/exposure-sources.md,
 * "Automatic justETF by ISIN"). Bond funds get their countries only.
 */
export interface ExposureAutomatic {
    /** justETF's date for the weights (yyyy-mm-dd); null if it gives none or nothing was read yet. */
    asOf: string | null;
    /** The last attempt to read justETF, successful or not; null before the first one. */
    fetchedAt: string | null;
    /** Why the last attempt failed; null after a success, or when justETF does not cover the fund. */
    error: string | null;
}

/**
 * PAGE: read from the issuer's page; JUSTETF: filled from justETF, because the issuer's page does not publish it or there
 * is none; TYPED: typed by hand before instruments became server-managed.
 */
export type ExposureOrigin = 'PAGE' | 'JUSTETF' | 'TYPED';

export const EXPOSURE_DIMENSIONS = ['COUNTRY', 'REGION', 'SECTOR', 'CURRENCY'] as const;
export type ExposureDimension = (typeof EXPOSURE_DIMENSIONS)[number];

/** The slice key for the remainder up to 100% of the weights. */
export const OTHER_SLICE = 'OTHER';

export interface ExposureSlice {
    /**
     * COUNTRY: ISO code; REGION: a {@link Region}; SECTOR: a {@link Sector} or `ASSET_CLASS_<class>` for non-equity
     * instruments without sector weights; CURRENCY: ISO 4217 code. `OTHER` in every dimension.
     */
    key: string;
    value: number;
    /** Fraction of the report's total; null when the total is 0. */
    weight: number | null;
}

export interface ExposureBreakdown {
    /** By value descending, OTHER last. */
    slices: ExposureSlice[];
    /** Positions without weights for this dimension. `weight` is null when the total is 0 (then `slices` is empty). */
    unclassified: { value: number; weight: number | null };
}

export interface ExposureInstrument {
    instrumentId: number;
    name: string;
    isin: string;
    assetClass: AssetClass;
    /** Null without a quote: then left out of the breakdowns. */
    value: number | null;
    /** Fraction of the total; null without a quote. */
    weight: number | null;
    /** Has country weights: classified for COUNTRY, REGION and CURRENCY. */
    countries: boolean;
    /**
     * Classified for SECTOR: has sector weights, or is a non-equity instrument (it then counts under its
     * `ASSET_CLASS_*` slice).
     */
    sectors: boolean;
}

/** `GET /reports/exposure`: the open positions today, split across each dimension. */
export interface ExposureReport {
    asOf: string;
    currency: 'EUR';
    refreshing: boolean;
    total: number;
    dimensions: Record<ExposureDimension, ExposureBreakdown>;
    /** Every open position, by value descending. */
    instruments: ExposureInstrument[];
}

export const PORTFOLIO_RANGES = ['1D', '1W', '1M', '3M', 'YTD', '1Y', 'ALL'] as const;
export type PortfolioRange = (typeof PORTFOLIO_RANGES)[number];

/** The earliest `from` the custom range accepts (yyyy-mm-dd); `to` may be today at the latest. */
export const PORTFOLIO_HISTORY_MIN_DATE = '2000-01-01';

/** What `GET /reports/portfolio-history` is asked for: a preset range, or a custom one (both dates, `from` ≤ `to`). */
export type PortfolioPeriod = { range: PortfolioRange } | { from: string; to: string };

export interface PortfolioHistoryPoint {
    /** The day; on INTRADAY points, the session day. */
    date: string;
    /** INTRADAY only: the instant of the prices (ISO); null on daily and weekly points. */
    at: string | null;
    /** Market value of the positions at the end of the day (INTRADAY: at `at`). */
    value: number;
    /** Cost basis of the open positions that day. */
    invested: number;
    /** Some position was valued at a trade's price instead of a close. */
    estimated: boolean;
    /**
     * Earned from the start of the range up to this point, without the money put in or taken out meanwhile; null when the
     * value at the start is unknown.
     */
    gain: number | null;
    /** `gain` over the money put in (value at the start plus buys), a fraction; null also when nothing was put in. */
    returnOnInvested: number | null;
    /** The buys since the start of the range, fees included. */
    bought: number;
}

/** `GET /reports/portfolio-history`: days without a value for some position are left out. */
export interface PortfolioHistory {
    from: string;
    to: string;
    /**
     * INTRADAY for 1D: one session day (`from` = `to`), from the open (valued at the previous close) to the latest
     * quote, at most 5 minutes apart. WEEK past 400 days: one point per ISO week, plus `to`. DAY otherwise.
     */
    interval: 'INTRADAY' | 'DAY' | 'WEEK';
    /** INTRADAY only: when that trading day starts and ends (ISO), even if it isn't over yet. */
    session: { opensAt: string; closesAt: string } | null;
    points: PortfolioHistoryPoint[];
}
