/** Pure logic of the portfolio analysis (docs/phase-7-analysis.md): the exposure editor and the Analisi section. */
import type {
    ExposureBreakdown,
    ExposureDimension,
    ExposureInstrument,
    ExposureWeight,
    PortfolioPeriod,
    PortfolioRange,
} from '../types/analysis';
import { OTHER_SLICE, PORTFOLIO_RANGES } from '../types/analysis';
import type { PerformanceTotal } from '../types/reports';
import { appTimeZoneOffset, parseDecimal, PERCENT_DECIMALS, type AppLocale } from './format';
import { monthTicks } from './reports';

/** Factsheets round: a list may add up to this much over 100 (the backend's tolerance). */
export const EXPOSURE_TOTAL_TOLERANCE = 0.05;

/** The backend's limit of entries per list. */
export const MAX_EXPOSURE_ROWS = 100;

export interface ExposureRow {
    /** Stable within the editor, for React keys and for mapping the API's field errors back. */
    id: number;
    key: string | null;
    /** As typed. */
    weight: string;
}

export type ExposureRowError = 'key' | 'duplicate' | 'weightRequired' | 'weight' | 'tooManyDecimals' | 'range';

export interface ExposureValidation {
    /** One entry per row: why it can't be saved, or null. */
    rowErrors: (ExposureRowError | null)[];
    /** Sum of the readable weights, rounded to 2 decimals. */
    total: number;
    /** What is left up to 100 ("Altro"), never below 0. */
    other: number;
    /** Over 100 plus the tolerance: the backend refuses it (EXPOSURE_TOTAL). */
    overTotal: boolean;
    /** The weights to send, with the id of the row each comes from; null while a row has an error. */
    weights: (ExposureWeight & { rowId: number })[] | null;
}

/**
 * Checks one list of the exposure editor as the API will: a key per row, no duplicates, 0 < weight ≤ 100 with at most
 * 2 decimals, and a total of at most 100 (+0.05). Rows left completely empty are ignored. The total is added in
 * hundredths, so it never drifts.
 */
export function validateExposure(rows: ExposureRow[], locale: AppLocale): ExposureValidation {
    const seen = new Set<string>();
    let units = 0;
    const weights: (ExposureWeight & { rowId: number })[] = [];
    const rowErrors = rows.map((row): ExposureRowError | null => {
        if (row.key == null && row.weight.trim() === '') return null;
        const parsed = parseDecimal(row.weight, locale, PERCENT_DECIMALS);
        if (parsed.value != null && parsed.value > 0 && parsed.value <= 100) units += Math.round(parsed.value * 100);
        if (row.key == null) return 'key';
        if (seen.has(row.key)) return 'duplicate';
        seen.add(row.key);
        if (parsed.error === 'tooManyDecimals') return 'tooManyDecimals';
        if (parsed.value == null) return row.weight.trim() === '' ? 'weightRequired' : 'weight';
        if (parsed.value <= 0 || parsed.value > 100) return 'range';
        weights.push({ key: row.key, weight: parsed.value, rowId: row.id });
        return null;
    });
    const total = units / 100;
    const overTotal = units > (100 + EXPOSURE_TOTAL_TOLERANCE) * 100 + 1e-6;
    return {
        rowErrors,
        total,
        other: Math.max(0, (10_000 - units) / 100),
        overTotal,
        weights: rowErrors.every(e => e === null) ? weights : null,
    };
}

/**
 * The row a Bean Validation field error points at: `countries[2].weight` is the third weight sent in `countries`.
 * Null when the field is not about one entry of that list.
 */
export function fieldErrorEntry(field: string, list: string): number | null {
    const match = new RegExp(`^${list}\\[(\\d+)\\]`).exec(field);
    return match ? Number(match[1]) : null;
}

/** How a breakdown row is drawn: a named slice, the remainder up to 100% ("Altro") or the unclassified part. */
export type BreakdownKind = 'slice' | 'other' | 'unclassified';

export interface BreakdownRow {
    key: string;
    kind: BreakdownKind;
    value: number;
    /** Fraction of the total; null when the total is 0. */
    weight: number | null;
    /** Colour slot (1-based) for the first named slices; null for the rest, OTHER and unclassified. */
    slot: number | null;
}

/** The key of the unclassified row (not a slice key the API sends). */
export const UNCLASSIFIED_ROW = 'UNCLASSIFIED';

/** Named slices that get a colour of their own; the smaller ones share one neutral colour. */
export const COLORED_SLICES = 7;

/**
 * The rows of a breakdown in display order: named slices by value (largest first), then OTHER, then the unclassified
 * part. Empty slices are left out. The first {@link COLORED_SLICES} named slices get colour slots in order.
 */
export function breakdownRows(breakdown: ExposureBreakdown | undefined, colored = COLORED_SLICES): BreakdownRow[] {
    if (!breakdown) return [];
    const named = breakdown.slices
        .filter(s => s.key !== OTHER_SLICE && s.value > 0)
        .sort((a, b) => b.value - a.value);
    const rows: BreakdownRow[] = named.map((s, index) => ({
        key: s.key,
        kind: 'slice',
        value: s.value,
        weight: s.weight,
        slot: index < colored ? index + 1 : null,
    }));
    for (const s of breakdown.slices) {
        if (s.key === OTHER_SLICE && s.value > 0) rows.push({ key: s.key, kind: 'other', value: s.value, weight: s.weight, slot: null });
    }
    if (breakdown.unclassified.value > 0) {
        rows.push({
            key: UNCLASSIFIED_ROW,
            kind: 'unclassified',
            value: breakdown.unclassified.value,
            weight: breakdown.unclassified.weight,
            slot: null,
        });
    }
    return rows;
}

/**
 * The positions that still need weights for a dimension: region and currency come from the countries, so they follow
 * the `countries` flag; `sectors` is already true for a non-equity instrument (it counts under its asset class).
 */
export function unclassifiedInstruments(instruments: ExposureInstrument[], dimension: ExposureDimension): ExposureInstrument[] {
    return instruments.filter(i => (dimension === 'SECTOR' ? !i.sectors : !i.countries));
}

/** The value chart's x-axis ticks: the first point of each month over long ranges, else days; thinned to fit. */
export function historyTicks(dates: readonly string[], maxTicks: number): { ticks: string[]; unit: 'day' | 'month' } {
    if (dates.length === 0) return { ticks: [], unit: 'day' };
    const first = new Date(`${dates[0]}T00:00:00`).getTime();
    const last = new Date(`${dates[dates.length - 1]}T00:00:00`).getTime();
    const spanDays = (last - first) / 86_400_000;
    if (spanDays <= 92) return { ticks: monthTicks(dates, maxTicks), unit: 'day' };
    const monthStarts = dates.filter((date, i) => i === 0 || date.slice(0, 7) !== dates[i - 1].slice(0, 7));
    // The range's first, often partial, month would crowd its neighbour: start from the first full one.
    const candidates = monthStarts.length > 1 ? monthStarts.slice(1) : monthStarts;
    return { ticks: monthTicks(candidates, maxTicks), unit: 'month' };
}

/** The value chart's tabs: the API's preset ranges, then a custom range picked with two dates. */
export type RangeTab = PortfolioRange | 'CUSTOM';
export const RANGE_TABS: readonly RangeTab[] = [...PORTFOLIO_RANGES, 'CUSTOM'];

/** The custom range as the date picker holds it: yyyy-mm-dd or null for a date not chosen yet. */
export type DateRange = [string | null, string | null];

/** The period a tab asks for: the custom one only once both dates are chosen (null until then), earlier date first. */
export function selectedPeriod(tab: RangeTab, custom: DateRange): PortfolioPeriod | null {
    if (tab !== 'CUSTOM') return { range: tab };
    const [start, end] = custom.map(date => date?.slice(0, 10) ?? null);
    if (!start || !end) return null;
    return start <= end ? { from: start, to: end } : { from: end, to: start };
}

/** Identifies a period, so an answer can be matched with the selection it was asked for; null for no period. */
export function periodKey(period: PortfolioPeriod | null): string | null {
    if (!period) return null;
    return 'range' in period ? period.range : `${period.from}/${period.to}`;
}

/** `GET /reports/portfolio-history`'s query: `range`, or `from` and `to` for a custom range. */
export function portfolioHistoryQuery(period: PortfolioPeriod): Record<string, string> {
    return 'range' in period ? { range: period.range } : { from: period.from, to: period.to };
}

/** Tick spacings of the intraday axis, in minutes: the smallest that fits is used. */
const INTRADAY_TICK_MINUTES = [5, 10, 15, 30, 60, 120, 180, 240, 360];

/**
 * The intraday chart's x-axis ticks (epoch ms, ascending input): round times of the day in the app's time zone (every
 * hour, every 2 hours...), as close together as `maxTicks` allows. A span too short for any round time gets its first
 * point. `offset` gives the time zone's offset at an instant; the session's is taken from its first point.
 */
export function intradayTicks(times: readonly number[], maxTicks: number, offset: (ms: number) => number = appTimeZoneOffset): number[] {
    if (times.length === 0) return [];
    const first = times[0];
    const shift = offset(first);
    const start = first + shift;
    const end = times[times.length - 1] + shift;
    for (const minutes of INTRADAY_TICK_MINUTES) {
        const step = minutes * 60_000;
        const firstTick = Math.ceil(start / step) * step;
        const count = firstTick > end ? 0 : Math.floor((end - firstTick) / step) + 1;
        if (count === 0) return [first];
        if (count <= Math.max(1, maxTicks)) return Array.from({ length: count }, (_, i) => firstTick + i * step - shift);
    }
    const step = INTRADAY_TICK_MINUTES[INTRADAY_TICK_MINUTES.length - 1] * 60_000;
    return [Math.ceil(start / step) * step - shift];
}

export interface GainBreakdown {
    /** grossGain − realizedGain: the open positions' gain; null without a quote. */
    unrealized: number | null;
    realized: number;
    /** Already inside the gains above ("di cui"). */
    fees: number;
    taxesPaid: number;
    estimatedTax: number | null;
    gross: number | null;
    net: number | null;
    /** Losses that no gain absorbs in the estimate, kept for future ETC and share gains; not inside net. */
    offsettableLosses: number;
    /** The most tax those losses can save later. */
    lossTaxCredit: number;
}

/** The gain card's figures from `/reports/performance`'s `total`. */
export function gainBreakdown(total: PerformanceTotal): GainBreakdown {
    return {
        unrealized: total.grossGain == null ? null : Math.round((total.grossGain - total.realizedGain) * 100) / 100,
        realized: total.realizedGain,
        fees: total.fees,
        taxesPaid: total.realizedTaxes,
        estimatedTax: total.estimatedTax,
        gross: total.grossGain,
        net: total.netGain,
        offsettableLosses: total.offsettableLosses,
        lossTaxCredit: total.lossTaxCredit,
    };
}
