import type { AssetClass } from './investments';

/**
 * Phase 7 portfolio analysis (docs/phase-7-analysis.md). Exposure weights are percent values with up to 2 decimals
 * (63.2 means 63.2%); the report's `weight` fields are fractions of its total with 4 decimals, like the Phase 4 reports.
 */

/** The 11 GICS sectors, in the order the editor offers them (alphabetical by key, as the backend's enum). */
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

/** `GET` and `PUT /instruments/{id}/exposure`: lists sorted by weight, descending. */
export interface InstrumentExposure {
    instrumentId: number;
    /** When the weights were last saved; null if never. */
    updatedAt: string | null;
    countries: ExposureWeight[];
    sectors: ExposureWeight[];
}

/** Body of `PUT /instruments/{id}/exposure`: both lists required (possibly empty), at most 100 entries each. */
export interface InstrumentExposureRequest {
    countries: ExposureWeight[];
    sectors: ExposureWeight[];
}

export const EXPOSURE_DIMENSIONS = ['COUNTRY', 'REGION', 'SECTOR', 'CURRENCY'] as const;
export type ExposureDimension = (typeof EXPOSURE_DIMENSIONS)[number];

/** The slice key for the remainder up to 100% of the typed weights. */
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

export const PORTFOLIO_RANGES = ['1M', '3M', 'YTD', '1Y', 'ALL'] as const;
export type PortfolioRange = (typeof PORTFOLIO_RANGES)[number];

export interface PortfolioHistoryPoint {
    date: string;
    /** Market value of the positions at the end of the day. */
    value: number;
    /** Cost basis of the open positions that day. */
    invested: number;
    /** Some position was valued at a trade's price instead of a close. */
    estimated: boolean;
}

/** `GET /reports/portfolio-history`: days without a value for some position are left out. */
export interface PortfolioHistory {
    from: string;
    to: string;
    /** WEEK past 400 days: one point per ISO week, plus `to`. */
    interval: 'DAY' | 'WEEK';
    points: PortfolioHistoryPoint[];
}
