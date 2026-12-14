import type { ComponentType } from 'react';
import type { TFunction } from 'i18next';
import type { WidgetInstance, WidgetType } from '../../types/dashboard';
import { BudgetsCard, DriftCard } from '../planning/DashboardCards';
import { CATALOG, type CatalogEntry } from './catalog';
import { BreakdownWidget, GainBreakdownWidget, PortfolioValueWidget } from './widgets/AnalysisWidgets';
import { CashFlowWidget } from './widgets/CashFlowWidget';
import { MonthTableWidget, NetWorthHistoryWidget } from './widgets/HistoryWidgets';
import {
    AllocationWidget,
    InvestmentsWidget,
    LiquidityWidget,
    NetWorthWidget,
    OtherAssetsWidget,
    PerformanceWidget,
} from './widgets/NetWorthWidgets';

export interface WidgetDefinition extends CatalogEntry {
    /** Renders a SectionCard; reads shared data through useDashboardData(). */
    Widget: ComponentType<{ settings: Record<string, string> }>;
}

const widgetComponents: Readonly<Record<WidgetType, WidgetDefinition['Widget']>> = {
    netWorth: NetWorthWidget,
    liquidity: LiquidityWidget,
    investments: InvestmentsWidget,
    otherAssets: OtherAssetsWidget,
    allocation: AllocationWidget,
    performance: PerformanceWidget,
    budgets: BudgetsCard,
    allocationDrift: DriftCard,
    netWorthHistory: NetWorthHistoryWidget,
    monthTable: MonthTableWidget,
    portfolioValue: PortfolioValueWidget,
    breakdown: BreakdownWidget,
    gainBreakdown: GainBreakdownWidget,
    cashFlow: CashFlowWidget,
};

/** The widget types in catalog order: the order of `CATALOG` in `catalog.ts`, which the "add widget" drawer lists. */
export const WIDGET_ORDER = Object.keys(CATALOG) as WidgetType[];

/**
 * The catalog with each widget's component. To register a widget: add its type to `WIDGET_TYPES`, its sizes and
 * settings to `CATALOG` (`catalog.ts`, where its position sets its place in the drawer), an adapter in `widgets/`, its
 * component here, and its i18n keys (both languages). To show it by default, add it to `defaultLayout()` too; users
 * who saved a layout find it in the catalog. TypeScript fails until every type has an entry in both tables.
 */
export const REGISTRY = Object.fromEntries(
    WIDGET_ORDER.map(type => [type, { ...CATALOG[type], Widget: widgetComponents[type] }]),
) as Readonly<Record<WidgetType, WidgetDefinition>>;

/** A widget's name for labels ("remove …"): its catalog title, or the instance's own. */
export function widgetTitle(t: TFunction, widget: WidgetInstance): string {
    const definition = REGISTRY[widget.type];
    return definition.instanceTitle?.(t, widget.settings ?? {}) ?? t(`dashboard.widgets.${widget.type}.title`);
}
