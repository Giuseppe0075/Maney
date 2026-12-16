/** Pure logic of the portfolio analysis (docs/phase-7-analysis.md): the Analisi section. */
import type {
    ExposureBreakdown,
    ExposureDimension,
    ExposureInstrument,
    PortfolioHistory,
    PortfolioHistoryPoint,
    PortfolioPeriod,
    PortfolioRange,
} from '../types/analysis';
import { OTHER_SLICE, PORTFOLIO_RANGES } from '../types/analysis';
import type { PerformanceTotal } from '../types/reports';
import { appTimeZoneOffset } from './format';
import { monthTicks } from './reports';

/** How a breakdown row is drawn: a named slice, the rest ("Altro": small slices and the remainder up to 100%) or the unclassified part. */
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

/** Named slices with a row of their own; the smaller ones are added to OTHER. */
export const LISTED_SLICES = 15;

/**
 * The rows of a breakdown in display order: named slices by value (largest first), then OTHER, then the unclassified
 * part. Empty slices are left out. The first {@link COLORED_SLICES} named slices get colour slots in order; the ones
 * past {@link LISTED_SLICES} are added to OTHER, so the rows still sum to the total.
 */
export function breakdownRows(
    breakdown: ExposureBreakdown | undefined,
    colored = COLORED_SLICES,
    listed = LISTED_SLICES,
): BreakdownRow[] {
    if (!breakdown) return [];
    const named = breakdown.slices
        .filter(s => s.key !== OTHER_SLICE && s.value > 0)
        .sort((a, b) => b.value - a.value);
    const rows: BreakdownRow[] = named.slice(0, listed).map((s, index) => ({
        key: s.key,
        kind: 'slice',
        value: s.value,
        weight: s.weight,
        slot: index < colored ? index + 1 : null,
    }));
    const rest = [...named.slice(listed), ...breakdown.slices.filter(s => s.key === OTHER_SLICE && s.value > 0)];
    if (rest.length > 0) {
        rows.push({
            key: OTHER_SLICE,
            kind: 'other',
            value: rest.reduce((sum, s) => sum + s.value, 0),
            weight: rest.reduce<number | null>((sum, s) => (sum == null || s.weight == null ? null : sum + s.weight), 0),
            slot: null,
        });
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

/**
 * The start and end of the value chart's time axis (epoch ms) during a session: the whole trading day, so one that isn't
 * over leaves room on the right; wider only if a quote falls outside it.
 */
export function sessionSpan({ points, session }: PortfolioHistory): [number, number] {
    const times = points.map(pointTime);
    const limits = session ? [Date.parse(session.opensAt), Date.parse(session.closesAt)] : [];
    return [Math.min(...limits, ...times), Math.max(...limits, ...times)];
}

/** The moment of an intraday point (epoch ms). */
export const pointTime = (point: PortfolioHistoryPoint) => Date.parse(point.at ?? point.date);

/** Where each point sits across the chart, from 0 (left) to 1 (right): by its time in a session, else evenly spaced. */
export function pointPositions(history: PortfolioHistory): number[] {
    const { points } = history;
    if (history.interval !== 'INTRADAY') return points.map((_, index) => index / Math.max(1, points.length - 1));
    const [start, end] = sessionSpan(history);
    return points.map(p => (end > start ? (pointTime(p) - start) / (end - start) : 0));
}

/** The index of the position nearest to `at`; the first or last one when it is off either end. */
export function nearestPosition(positions: readonly number[], at: number): number {
    return positions.reduce((best, position, index) => (Math.abs(position - at) < Math.abs(positions[best] - at) ? index : best), 0);
}

/** The dates of two points dragged across on the chart, in either direction; null when they are the same day. */
export function draggedRange(points: readonly { date: string }[], drag: { from: number; to: number }): [string, string] | null {
    const from = points[drag.from]?.date;
    const to = points[drag.to]?.date;
    if (!from || !to || from === to) return null;
    return from < to ? [from, to] : [to, from];
}

/** What was earned between two points of the chart, by the same rule as each point's own gain since the range's start. */
export function gainBetween(
    from: Pick<PortfolioHistoryPoint, 'value' | 'gain' | 'bought'>,
    to: Pick<PortfolioHistoryPoint, 'gain' | 'bought'>,
): { gain: number | null; returnOnInvested: number | null } {
    if (from.gain == null || to.gain == null) return { gain: null, returnOnInvested: null };
    const gain = Math.round((to.gain - from.gain) * 100) / 100;
    const putIn = from.value + to.bought - from.bought;
    return { gain, returnOnInvested: putIn > 0 ? gain / putIn : null };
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
