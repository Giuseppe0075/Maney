import { describe, expect, it } from 'vitest';
import { CATALOG } from '../components/dashboard/catalog';
import { WIDGET_TYPES, type DashboardLayout, type WidgetType } from '../types/dashboard';
import {
    addWidget,
    breakpointOf,
    canAdd,
    defaultLayout,
    gridItems,
    mergeEdited,
    moveInStack,
    removeWidget,
    sameItems,
    sanitize,
    stackOrder,
    type WidgetCatalog,
    type WidgetSpec,
} from './dashboardLayout';

const tile: WidgetSpec = { single: true, size: { w: 4, h: 2, minW: 2, minH: 2 } };
const catalog = Object.fromEntries(WIDGET_TYPES.map(type => [type, tile])) as Record<WidgetType, WidgetSpec>;
catalog.netWorthHistory = { single: true, size: { w: 12, h: 9, minW: 4, minH: 6 } };
catalog.breakdown = {
    single: false,
    size: { w: 12, h: 9, minW: 4, minH: 6 },
    settings: [{ key: 'dimension', options: ['COUNTRY', 'REGION', 'SECTOR', 'CURRENCY'] }],
};
const TEST_CATALOG: WidgetCatalog = catalog;

const layoutOf = (layout: Partial<DashboardLayout>): DashboardLayout => ({ widgets: [], layouts: {}, ...layout });

describe('defaultLayout', () => {
    it("reproduces today's order with the type names as ids", () => {
        const layout = defaultLayout();
        expect(layout.widgets.map(w => w.id)).toEqual(layout.widgets.map(w => w.type));
        expect(stackOrder(layout)).toEqual([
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
        ]);
        expect(Object.keys(layout.layouts)).toEqual(['lg']);
    });

    it('is already clean for the real catalog: no size below a minimum, nothing moved', () => {
        expect(sanitize(defaultLayout(), CATALOG)).toEqual(defaultLayout());
    });

    it('gives the default widgets their catalog sizes', () => {
        for (const item of defaultLayout().layouts.lg ?? []) {
            const { w, h } = CATALOG[item.i as WidgetType].size;
            expect([item.i, item.w, item.h]).toEqual([item.i, w, h]);
        }
    });
});

describe('sanitize', () => {
    it('refuses what is not a layout', () => {
        expect(sanitize(null, TEST_CATALOG)).toBeNull();
        expect(sanitize('x', TEST_CATALOG)).toBeNull();
        expect(sanitize({ layouts: {} }, TEST_CATALOG)).toBeNull();
    });

    it('drops unknown types, bad and repeated ids, and extra single widgets', () => {
        const clean = sanitize(
            {
                widgets: [
                    { id: 'a', type: 'netWorth' },
                    { id: 'b', type: 'removedWidget' },
                    { id: 'a', type: 'liquidity' },
                    { id: 'c', type: 'netWorth' },
                    { id: 'not valid!', type: 'liquidity' },
                    { id: 'd', type: 'breakdown' },
                    { id: 'e', type: 'breakdown' },
                ],
                layouts: { lg: [] },
            },
            TEST_CATALOG,
        );
        expect(clean?.widgets.map(w => w.id)).toEqual(['a', 'd', 'e']);
    });

    it('drops grid items naming no widget, and repeated items', () => {
        const clean = sanitize(
            {
                widgets: [{ id: 'a', type: 'liquidity' }],
                layouts: {
                    lg: [
                        { i: 'a', x: 0, y: 0, w: 4, h: 2 },
                        { i: 'a', x: 4, y: 0, w: 4, h: 2 },
                        { i: 'ghost', x: 0, y: 2, w: 4, h: 2 },
                    ],
                },
            },
            TEST_CATALOG,
        );
        expect(clean?.layouts.lg).toEqual([{ i: 'a', x: 0, y: 0, w: 4, h: 2 }]);
    });

    it('keeps known setting values only', () => {
        const clean = sanitize(
            {
                widgets: [
                    { id: 'd', type: 'breakdown', settings: { dimension: 'SECTOR', colour: 'red' } },
                    { id: 'e', type: 'breakdown', settings: { dimension: 'PLANET' } },
                    { id: 'a', type: 'liquidity', settings: { dimension: 'SECTOR' } },
                ],
                layouts: {},
            },
            TEST_CATALOG,
        );
        expect(clean?.widgets).toEqual([
            { id: 'd', type: 'breakdown', settings: { dimension: 'SECTOR' } },
            { id: 'e', type: 'breakdown' },
            { id: 'a', type: 'liquidity' },
        ]);
    });

    it('places widgets without an lg item at the bottom', () => {
        const clean = sanitize(
            {
                widgets: [
                    { id: 'a', type: 'liquidity' },
                    { id: 'h', type: 'netWorthHistory' },
                    { id: 'b', type: 'investments' },
                ],
                layouts: { lg: [{ i: 'a', x: 0, y: 3, w: 4, h: 2 }] },
            },
            TEST_CATALOG,
        );
        expect(clean?.layouts.lg).toEqual([
            { i: 'a', x: 0, y: 3, w: 4, h: 2 },
            { i: 'h', x: 0, y: 5, w: 12, h: 9 },
            { i: 'b', x: 0, y: 14, w: 4, h: 2 },
        ]);
    });

    it('completes a saved sm or xs breakpoint, and leaves missing ones derived', () => {
        const clean = sanitize(
            {
                widgets: [
                    { id: 'a', type: 'liquidity' },
                    { id: 'b', type: 'investments' },
                ],
                layouts: { lg: [], xs: [{ i: 'b', x: 0, y: 0, w: 1, h: 1 }] },
            },
            TEST_CATALOG,
        );
        expect(clean?.layouts.xs).toEqual([
            { i: 'b', x: 0, y: 0, w: 1, h: 1 },
            { i: 'a', x: 0, y: 1, w: 1, h: 1 },
        ]);
        expect(clean?.layouts.sm).toBeUndefined();
    });

    it('clamps sizes to the minimums and the column count', () => {
        const clean = sanitize(
            {
                widgets: [
                    { id: 'h', type: 'netWorthHistory' },
                    { id: 'a', type: 'liquidity' },
                ],
                layouts: {
                    lg: [
                        { i: 'h', x: 10, y: -3, w: 1, h: 2 },
                        { i: 'a', x: 11, y: 0, w: 40, h: 500 },
                    ],
                    sm: [{ i: 'h', x: 5, y: 0, w: 1, h: 6 }],
                },
            },
            TEST_CATALOG,
        );
        expect(clean?.layouts.lg).toEqual([
            { i: 'h', x: 8, y: 0, w: 4, h: 6 },
            { i: 'a', x: 0, y: 0, w: 12, h: 100 },
        ]);
        // sm halves the minimum width (4 → 2 of 6 columns).
        expect(clean?.layouts.sm?.[0]).toEqual({ i: 'h', x: 4, y: 0, w: 2, h: 6 });
    });
});

describe('addWidget and removeWidget', () => {
    it('adds at the bottom of every saved breakpoint', () => {
        const base = layoutOf({
            widgets: [{ id: 'a', type: 'liquidity' }],
            layouts: { lg: [{ i: 'a', x: 0, y: 0, w: 4, h: 2 }], xs: [{ i: 'a', x: 0, y: 0, w: 1, h: 1 }] },
        });
        const added = addWidget(base, 'netWorthHistory', 'new', TEST_CATALOG);
        expect(added.widgets).toEqual([...base.widgets, { id: 'new', type: 'netWorthHistory' }]);
        expect(added.layouts.lg?.[1]).toEqual({ i: 'new', x: 0, y: 2, w: 12, h: 9 });
        expect(added.layouts.xs?.[1]).toEqual({ i: 'new', x: 0, y: 1, w: 1, h: 1 });
        expect(added.layouts.sm).toBeUndefined();
        expect(stackOrder(added)).toEqual(['a', 'new']);
    });

    it('starts another breakdown on an unused dimension', () => {
        let layout = addWidget(layoutOf({ layouts: { lg: [] } }), 'breakdown', 'b1', TEST_CATALOG);
        layout = addWidget(layout, 'breakdown', 'b2', TEST_CATALOG);
        expect(layout.widgets.map(w => w.settings?.dimension)).toEqual(['COUNTRY', 'REGION']);
    });

    it('allows a single widget only once', () => {
        const layout = defaultLayout();
        expect(canAdd(layout, 'netWorth', TEST_CATALOG)).toBe(false);
        expect(canAdd(layout, 'breakdown', TEST_CATALOG)).toBe(true);
        expect(canAdd(removeWidget(layout, 'netWorth'), 'netWorth', TEST_CATALOG)).toBe(true);
    });

    it('removes the widget from every breakpoint', () => {
        const layout = moveInStack(defaultLayout(), 'liquidity', 1);
        const removed = removeWidget(layout, 'liquidity');
        expect(removed.widgets.some(w => w.id === 'liquidity')).toBe(false);
        expect(removed.layouts.lg?.some(item => item.i === 'liquidity')).toBe(false);
        expect(removed.layouts.xs?.some(item => item.i === 'liquidity')).toBe(false);
    });
});

describe('the phone stack', () => {
    it('follows lg row by row until the user orders it', () => {
        const layout = layoutOf({
            widgets: [
                { id: 'a', type: 'liquidity' },
                { id: 'b', type: 'investments' },
                { id: 'c', type: 'otherAssets' },
            ],
            layouts: {
                lg: [
                    { i: 'a', x: 6, y: 0, w: 6, h: 2 },
                    { i: 'b', x: 0, y: 2, w: 6, h: 2 },
                    { i: 'c', x: 0, y: 0, w: 6, h: 2 },
                ],
            },
        });
        expect(stackOrder(layout)).toEqual(['c', 'a', 'b']);
    });

    it('stores the xs order when moved, and ignores moves past the ends', () => {
        const moved = moveInStack(defaultLayout(), 'liquidity', -1);
        expect(stackOrder(moved).slice(0, 2)).toEqual(['liquidity', 'netWorth']);
        expect(moved.layouts.xs?.[0]).toEqual({ i: 'liquidity', x: 0, y: 0, w: 1, h: 1 });
        expect(moved.layouts.lg).toEqual(defaultLayout().layouts.lg);
        expect(moveInStack(moved, 'liquidity', -1)).toBe(moved);
        expect(moveInStack(moved, 'monthTable', 1)).toBe(moved);
    });
});

describe('mergeEdited', () => {
    it('stores only the edited breakpoint, stripped, keeping the others', () => {
        const base = moveInStack(defaultLayout(), 'liquidity', 1);
        const edited = mergeEdited(base, 'sm', [
            { i: 'netWorth', x: 0, y: 0, w: 6, h: 4, minW: 2, moved: false } as never,
            { i: 'ghost', x: 0, y: 4, w: 6, h: 4 },
        ]);
        expect(edited.layouts.sm).toEqual([{ i: 'netWorth', x: 0, y: 0, w: 6, h: 4 }]);
        expect(edited.layouts.lg).toBe(base.layouts.lg);
        expect(edited.layouts.xs).toBe(base.layouts.xs);
    });

    it("keeps y within the API's limit", () => {
        const edited = mergeEdited(defaultLayout(), 'lg', [{ i: 'netWorth', x: 0, y: 1500, w: 12, h: 5 }]);
        expect(edited.layouts.lg).toEqual([{ i: 'netWorth', x: 0, y: 1000, w: 12, h: 5 }]);
    });

    it('tells a real change from the same cells', () => {
        const lg = defaultLayout().layouts.lg!;
        expect(sameItems(lg, [...lg].reverse())).toBe(true);
        expect(sameItems(lg, lg.map(item => (item.i === 'netWorth' ? { ...item, h: item.h + 1 } : item)))).toBe(false);
    });
});

describe('grid items', () => {
    it('derives sm from lg by halving both edges', () => {
        const sm = gridItems(defaultLayout(), 'sm', TEST_CATALOG);
        expect(sm.find(item => item.i === 'netWorth')).toMatchObject({ x: 0, w: 6 });
        const tilesRow = sm.find(item => item.i === 'liquidity')!.y;
        expect(sm.filter(item => item.y === tilesRow).map(item => [item.x, item.w])).toEqual([
            [0, 2],
            [2, 2],
            [4, 2],
        ]);
        expect(sm.find(item => item.i === 'netWorthHistory')).toMatchObject({ minW: 2, minH: 6, maxH: 100 });
    });

    it('measures breakpoints on the container', () => {
        expect(breakpointOf(1200)).toBe('lg');
        expect(breakpointOf(900)).toBe('lg');
        expect(breakpointOf(899)).toBe('sm');
        expect(breakpointOf(500)).toBe('sm');
        expect(breakpointOf(320)).toBe('xs');
    });
});
