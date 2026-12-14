/** The widgets the dashboard can show. Each one has an entry in `components/dashboard/registry.tsx`. */
export const WIDGET_TYPES = [
    'netWorth',
    'liquidity',
    'investments',
    'otherAssets',
    'allocation',
    'performance',
    'budgets',
    'allocationDrift',
    'netWorthHistory',
    'monthTable',
    'portfolioValue',
    'breakdown',
    'gainBreakdown',
    'cashFlow',
] as const;
export type WidgetType = (typeof WIDGET_TYPES)[number];

export const isWidgetType = (value: unknown): value is WidgetType =>
    typeof value === 'string' && (WIDGET_TYPES as readonly string[]).includes(value);

/** A widget on the page. `id` is the type name for the default widgets, a random UUID for the ones added later. */
export interface WidgetInstance {
    id: string;
    type: WidgetType;
    settings?: Record<string, string>;
}

/** The breakpoints of the grid container (not the viewport). `xs` is a plain stack, ordered by `y`. */
export const BREAKPOINTS = ['lg', 'sm', 'xs'] as const;
export type Breakpoint = (typeof BREAKPOINTS)[number];

/** A widget's place in a breakpoint's grid, in columns and rows. */
export interface GridItem {
    i: string;
    x: number;
    y: number;
    w: number;
    h: number;
}

/**
 * The saved arrangement (`GET`/`PUT /api/dashboard/layout`). Only the breakpoints the user arranged are present; the
 * others are derived (`sm` from `lg`, `xs` from the `lg` order).
 */
export interface DashboardLayout {
    widgets: WidgetInstance[];
    layouts: Partial<Record<Breakpoint, GridItem[]>>;
}

/** `GET /api/dashboard/layout` and `PUT`'s answer: `layout` is null until the user saves one. */
export interface DashboardLayoutResponse {
    layout: DashboardLayout | null;
}
