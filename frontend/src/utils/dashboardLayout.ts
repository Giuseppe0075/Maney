import {
    isWidgetType,
    type Breakpoint,
    type DashboardLayout,
    type GridItem,
    type WidgetInstance,
    type WidgetType,
} from '../types/dashboard';

/** What the layout functions need to know about a widget type (the registry provides it). */
export interface WidgetSpec {
    /** At most one instance on the page. */
    single: boolean;
    /** Size in `lg` columns and rows when added; the minimum it can be resized to. `sm` halves the widths. */
    size: { w: number; h: number; minW: number; minH: number };
    settings?: readonly { key: string; options: readonly string[] }[];
}
export type WidgetCatalog = Readonly<Record<WidgetType, WidgetSpec>>;

/** Grid breakpoints, measured on the grid container in px; `xs` is a stack, not a grid. */
export const GRID_BREAKPOINTS: Readonly<Record<Breakpoint, number>> = { lg: 900, sm: 500, xs: 0 };
export const GRID_COLS: Readonly<Record<Breakpoint, number>> = { lg: 12, sm: 6, xs: 1 };

/** The API's limits (backend validation). */
export const MAX_WIDGETS = 50;
const MAX_POSITION = 1000;
const MAX_ROWS = 100;
const ID_PATTERN = /^[A-Za-z0-9_-]{1,64}$/;

export const breakpointOf = (width: number): Breakpoint =>
    width >= GRID_BREAKPOINTS.lg ? 'lg' : width >= GRID_BREAKPOINTS.sm ? 'sm' : 'xs';

/**
 * The dashboard until the user saves another one: today's blocks in today's order, with the type names as ids. Only
 * `lg` is given; `sm` and `xs` follow from it.
 */
export function defaultLayout(): DashboardLayout {
    const lg: GridItem[] = [
        { i: 'netWorth', x: 0, y: 0, w: 12, h: 5 },
        { i: 'liquidity', x: 0, y: 5, w: 4, h: 2 },
        { i: 'investments', x: 4, y: 5, w: 4, h: 2 },
        { i: 'otherAssets', x: 8, y: 5, w: 4, h: 2 },
        { i: 'allocation', x: 0, y: 7, w: 6, h: 6 },
        { i: 'performance', x: 6, y: 7, w: 6, h: 6 },
        { i: 'budgets', x: 0, y: 13, w: 6, h: 6 },
        { i: 'allocationDrift', x: 6, y: 13, w: 6, h: 6 },
        { i: 'netWorthHistory', x: 0, y: 19, w: 12, h: 9 },
        { i: 'monthTable', x: 0, y: 28, w: 12, h: 8 },
    ];
    return { widgets: lg.map(item => ({ id: item.i, type: item.i as WidgetType })), layouts: { lg } };
}

const clamp = (value: number, min: number, max: number) => Math.min(Math.max(value, min), max);
const toInt = (value: unknown, fallback: number) =>
    typeof value === 'number' && Number.isFinite(value) ? Math.round(value) : fallback;

/** The minimum size of a widget in a breakpoint's grid. */
export function minSize(spec: WidgetSpec, breakpoint: Breakpoint): { minW: number; minH: number } {
    const cols = GRID_COLS[breakpoint];
    if (breakpoint === 'xs') return { minW: 1, minH: 1 };
    const minW = breakpoint === 'sm' ? Math.ceil(spec.size.minW / 2) : spec.size.minW;
    return { minW: Math.min(minW, cols), minH: spec.size.minH };
}

/** The row just below the lowest item. */
const bottom = (items: readonly GridItem[]) => items.reduce((max, item) => Math.max(max, item.y + item.h), 0);

/** A new item at the bottom of a breakpoint's grid, in the widget's default size. */
function placedAtBottom(id: string, spec: WidgetSpec, breakpoint: Breakpoint, items: readonly GridItem[]): GridItem {
    const y = Math.min(bottom(items), MAX_POSITION);
    if (breakpoint === 'xs') return { i: id, x: 0, y, w: 1, h: 1 };
    const cols = GRID_COLS[breakpoint];
    const w = breakpoint === 'sm' ? Math.min(cols, Math.ceil(spec.size.w / 2)) : Math.min(cols, spec.size.w);
    return { i: id, x: 0, y, w, h: spec.size.h };
}

function cleanSettings(raw: unknown, spec: WidgetSpec): Record<string, string> | undefined {
    if (!spec.settings || typeof raw !== 'object' || raw === null) return undefined;
    const values = raw as Record<string, unknown>;
    const settings: Record<string, string> = {};
    for (const setting of spec.settings) {
        const value = values[setting.key];
        if (typeof value === 'string' && setting.options.includes(value)) settings[setting.key] = value;
    }
    return Object.keys(settings).length > 0 ? settings : undefined;
}

function cleanItems(raw: unknown, breakpoint: Breakpoint, specs: ReadonlyMap<string, WidgetSpec>): GridItem[] {
    if (!Array.isArray(raw)) return [];
    const cols = GRID_COLS[breakpoint];
    const seen = new Set<string>();
    const items: GridItem[] = [];
    for (const entry of raw as unknown[]) {
        if (typeof entry !== 'object' || entry === null) continue;
        const item = entry as Record<string, unknown>;
        const id = item.i;
        if (typeof id !== 'string' || seen.has(id)) continue;
        const spec = specs.get(id);
        if (!spec) continue;
        seen.add(id);
        const { minW, minH } = minSize(spec, breakpoint);
        const w = clamp(toInt(item.w, minW), minW, cols);
        const h = clamp(toInt(item.h, minH), minH, MAX_ROWS);
        const x = clamp(toInt(item.x, 0), 0, cols - w);
        const y = clamp(toInt(item.y, 0), 0, MAX_POSITION);
        items.push({ i: id, x, y, w, h });
    }
    return items;
}

/**
 * Makes a saved layout safe for the current catalog, so a layout saved by an older version never breaks the page.
 * Drops unknown types, bad or repeated ids, extra instances of single widgets, unknown setting values and grid items
 * naming no widget; clamps sizes to the minimums and the column count; places widgets missing from a saved breakpoint
 * at its bottom (`lg` is always present). Null when the input is not a layout at all.
 */
export function sanitize(input: unknown, catalog: WidgetCatalog): DashboardLayout | null {
    if (typeof input !== 'object' || input === null) return null;
    const raw = input as { widgets?: unknown; layouts?: unknown };
    if (!Array.isArray(raw.widgets)) return null;

    const widgets: WidgetInstance[] = [];
    const specs = new Map<string, WidgetSpec>();
    const singles = new Set<WidgetType>();
    for (const entry of raw.widgets as unknown[]) {
        if (widgets.length >= MAX_WIDGETS) break;
        if (typeof entry !== 'object' || entry === null) continue;
        const { id, type, settings } = entry as Record<string, unknown>;
        if (typeof id !== 'string' || !ID_PATTERN.test(id) || specs.has(id) || !isWidgetType(type)) continue;
        const spec = catalog[type];
        if (spec.single) {
            if (singles.has(type)) continue;
            singles.add(type);
        }
        specs.set(id, spec);
        const clean = cleanSettings(settings, spec);
        widgets.push(clean ? { id, type, settings: clean } : { id, type });
    }

    const rawLayouts = typeof raw.layouts === 'object' && raw.layouts !== null ? (raw.layouts as Record<string, unknown>) : {};
    const layouts: DashboardLayout['layouts'] = {};
    for (const breakpoint of ['lg', 'sm', 'xs'] as const) {
        const present = breakpoint === 'lg' || Array.isArray(rawLayouts[breakpoint]);
        if (!present) continue;
        const items = cleanItems(rawLayouts[breakpoint], breakpoint, specs);
        const placed = new Set(items.map(item => item.i));
        for (const widget of widgets) {
            if (!placed.has(widget.id)) items.push(placedAtBottom(widget.id, catalog[widget.type], breakpoint, items));
        }
        layouts[breakpoint] = items;
    }
    return { widgets, layouts };
}

/** Whether the catalog's `type` can be added: single widgets only once, and never past the API's limit. */
export function canAdd(layout: DashboardLayout, type: WidgetType, catalog: WidgetCatalog): boolean {
    if (layout.widgets.length >= MAX_WIDGETS) return false;
    return !catalog[type].single || !layout.widgets.some(w => w.type === type);
}

/**
 * Adds a widget at the bottom of every breakpoint the layout has. Each setting takes the first option no other
 * instance of the type uses (a second breakdown starts on another dimension).
 */
export function addWidget(layout: DashboardLayout, type: WidgetType, id: string, catalog: WidgetCatalog): DashboardLayout {
    const spec = catalog[type];
    const siblings = layout.widgets.filter(w => w.type === type);
    const settings: Record<string, string> = {};
    for (const setting of spec.settings ?? []) {
        const used = new Set(siblings.map(w => w.settings?.[setting.key]));
        settings[setting.key] = setting.options.find(option => !used.has(option)) ?? setting.options[0];
    }
    const widget: WidgetInstance = Object.keys(settings).length > 0 ? { id, type, settings } : { id, type };
    const layouts: DashboardLayout['layouts'] = {};
    for (const breakpoint of ['lg', 'sm', 'xs'] as const) {
        const items = layout.layouts[breakpoint];
        if (items) layouts[breakpoint] = [...items, placedAtBottom(id, spec, breakpoint, items)];
    }
    return { widgets: [...layout.widgets, widget], layouts };
}

export function removeWidget(layout: DashboardLayout, id: string): DashboardLayout {
    const layouts: DashboardLayout['layouts'] = {};
    for (const breakpoint of ['lg', 'sm', 'xs'] as const) {
        const items = layout.layouts[breakpoint];
        if (items) layouts[breakpoint] = items.filter(item => item.i !== id);
    }
    return { widgets: layout.widgets.filter(w => w.id !== id), layouts };
}

export function changeSetting(layout: DashboardLayout, id: string, key: string, value: string): DashboardLayout {
    return {
        ...layout,
        widgets: layout.widgets.map(w => (w.id === id ? { ...w, settings: { ...w.settings, [key]: value } } : w)),
    };
}

const byRowThenColumn = (a: GridItem, b: GridItem) => a.y - b.y || a.x - b.x;

/** The order of the phone stack: the saved `xs` order once the user set one, else the `lg` grid read row by row. */
export function stackOrder(layout: DashboardLayout): string[] {
    const ids = new Set(layout.widgets.map(w => w.id));
    const source = layout.layouts.xs ?? layout.layouts.lg ?? [];
    const ordered = [...source].sort(byRowThenColumn).map(item => item.i).filter(i => ids.has(i));
    const listed = new Set(ordered);
    return [...ordered, ...layout.widgets.map(w => w.id).filter(id => !listed.has(id))];
}

/** Moves a widget one place up (-1) or down (+1) in the phone stack, which stores the `xs` order. */
export function moveInStack(layout: DashboardLayout, id: string, delta: -1 | 1): DashboardLayout {
    const order = stackOrder(layout);
    const from = order.indexOf(id);
    const to = from + delta;
    if (from < 0 || to < 0 || to >= order.length) return layout;
    [order[from], order[to]] = [order[to], order[from]];
    return { ...layout, layouts: { ...layout.layouts, xs: order.map((i, y) => ({ i, x: 0, y, w: 1, h: 1 })) } };
}

const strip = ({ i, x, y, w, h }: GridItem): GridItem => ({ i, x, y, w, h });

/**
 * Stores the arrangement the user made on one breakpoint, keeping the other saved ones and leaving the unsaved ones
 * derived. Items are stripped to `{ i, x, y, w, h }` (the grid adds its own fields) and must name a widget.
 */
export function mergeEdited(layout: DashboardLayout, breakpoint: Breakpoint, items: readonly GridItem[]): DashboardLayout {
    const ids = new Set(layout.widgets.map(w => w.id));
    return {
        ...layout,
        layouts: {
            ...layout.layouts,
            // A long stack of widgets could push an item past the API's limit for y.
            [breakpoint]: items.filter(item => ids.has(item.i)).map(item => ({ ...strip(item), y: Math.min(item.y, MAX_POSITION) })),
        },
    };
}

/** True when both lists place the same items in the same cells, in any order. */
export function sameItems(a: readonly GridItem[], b: readonly GridItem[]): boolean {
    if (a.length !== b.length) return false;
    const byId = new Map(a.map(item => [item.i, item]));
    return b.every(item => {
        const other = byId.get(item.i);
        return !!other && other.x === item.x && other.y === item.y && other.w === item.w && other.h === item.h;
    });
}

/** `sm` (6 columns) from `lg` (12): both edges of each item halved, so neighbours stay side by side. */
function halved(items: readonly GridItem[]): GridItem[] {
    return items.map(item => {
        const x = Math.floor(item.x / 2);
        const right = Math.floor((item.x + item.w) / 2);
        return { ...item, x, w: Math.max(1, right - x) };
    });
}

export interface GridLayoutItem extends GridItem {
    minW: number;
    minH: number;
    maxH: number;
}

/**
 * The items a grid breakpoint shows: the saved ones, or for an unsaved `sm` the `lg` ones halved; with the minimum
 * and maximum sizes the grid enforces while resizing (the API's row limit).
 */
export function gridItems(layout: DashboardLayout, breakpoint: 'lg' | 'sm', catalog: WidgetCatalog): GridLayoutItem[] {
    const types = new Map(layout.widgets.map(w => [w.id, w.type]));
    const lg = layout.layouts.lg ?? [];
    const items = breakpoint === 'lg' ? lg : (layout.layouts.sm ?? halved(lg));
    const cols = GRID_COLS[breakpoint];
    return items.flatMap(item => {
        const type = types.get(item.i);
        if (!type) return [];
        const { minW, minH } = minSize(catalog[type], breakpoint);
        const w = clamp(item.w, minW, cols);
        return [{ ...strip(item), w, h: clamp(item.h, minH, MAX_ROWS), x: clamp(item.x, 0, cols - w), minW, minH, maxH: MAX_ROWS }];
    });
}
