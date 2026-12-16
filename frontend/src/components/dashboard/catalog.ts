import type { TFunction } from 'i18next';
import { EXPOSURE_DIMENSIONS, type ExposureDimension } from '../../types/analysis';
import type { WidgetType } from '../../types/dashboard';
import type { WidgetSpec } from '../../utils/dashboardLayout';

export interface WidgetSetting {
    key: string;
    options: readonly string[];
    label: (t: TFunction) => string;
    optionLabel: (t: TFunction, value: string) => string;
}

/**
 * What the dashboard knows about a widget type besides its component (`registry.tsx` adds that). Its title and
 * catalog description are the i18n keys `dashboard.widgets.<type>.title` and `.description`.
 */
export interface CatalogEntry extends WidgetSpec {
    settings?: readonly WidgetSetting[];
    /** The title of one instance, when its settings change it (a breakdown names its dimension). */
    instanceTitle?: (t: TFunction, settings: Record<string, string>) => string;
}

/** A breakdown widget's dimension: its setting, or by country when the setting is missing. */
export const breakdownDimension = (settings: Record<string, string>): ExposureDimension =>
    EXPOSURE_DIMENSIONS.find(d => d === settings.dimension) ?? 'COUNTRY';

const dimensionLabel = (t: TFunction, dimension: ExposureDimension) => t(`analysis.breakdown.dimensions.${dimension}`);

/** "Ripartizione · Paese": the breakdown widget's visible title and its name in labels. */
export const breakdownTitle = (t: TFunction, settings: Record<string, string>) =>
    t('dashboard.widgets.breakdown.titleFor', { dimension: dimensionLabel(t, breakdownDimension(settings)) });

const dimensionSetting: WidgetSetting = {
    key: 'dimension',
    options: EXPOSURE_DIMENSIONS,
    label: t => t('analysis.breakdown.dimensionLabel'),
    optionLabel: (t, value) => dimensionLabel(t, breakdownDimension({ dimension: value })),
};

const tile = { w: 4, h: 2, minW: 2, minH: 2 };

/**
 * Sizes, limits and settings of every widget, in the order the "add widget" drawer lists them. Kept free of React so
 * the layout tests can use the real sizes. Sizes are in `lg` columns (of 12) and rows (40 px, 16 px apart).
 */
export const CATALOG: Readonly<Record<WidgetType, CatalogEntry>> = {
    netWorth: { single: true, size: { w: 12, h: 5, minW: 3, minH: 3 } },
    liquidity: { single: true, size: tile },
    investments: { single: true, size: tile },
    otherAssets: { single: true, size: tile },
    allocation: { single: true, size: { w: 6, h: 6, minW: 3, minH: 4 } },
    performance: { single: true, size: { w: 6, h: 6, minW: 3, minH: 3 } },
    budgets: { single: true, size: { w: 6, h: 6, minW: 3, minH: 3 } },
    allocationDrift: { single: true, size: { w: 6, h: 6, minW: 3, minH: 3 } },
    netWorthHistory: { single: true, size: { w: 12, h: 9, minW: 4, minH: 6 } },
    monthTable: { single: true, size: { w: 12, h: 8, minW: 4, minH: 4 } },
    portfolioValue: { single: true, size: { w: 8, h: 9, minW: 4, minH: 7 } },
    breakdown: {
        single: false,
        size: { w: 12, h: 7, minW: 4, minH: 5 },
        settings: [dimensionSetting],
        instanceTitle: breakdownTitle,
    },
    gainBreakdown: { single: true, size: { w: 4, h: 8, minW: 3, minH: 6 } },
    cashFlow: { single: true, size: { w: 12, h: 7, minW: 4, minH: 5 } },
};
