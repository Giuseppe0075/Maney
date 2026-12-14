import type { TFunction } from 'i18next';
import { REGIONS, SECTORS, OTHER_SLICE, type ExposureDimension, type Region, type Sector } from '../../types/analysis';
import type { AssetClass } from '../../types/investments';
import { UNCLASSIFIED_ROW, type BreakdownRow } from '../../utils/analysis';
import { countryName, currencyName } from '../../utils/countries';
import type { AppLocale } from '../../utils/format';
import { viz } from '../charts/style';

const ASSET_CLASSES: readonly AssetClass[] = ['EQUITY', 'BOND', 'COMMODITY', 'MONEY_MARKET', 'OTHER'];
const ASSET_CLASS_PREFIX = 'ASSET_CLASS_';

const isSector = (key: string): key is Sector => (SECTORS as readonly string[]).includes(key);
const isRegion = (key: string): key is Exclude<Region, 'OTHER'> =>
    key !== OTHER_SLICE && (REGIONS as readonly string[]).includes(key);
const isAssetClass = (key: string): key is AssetClass => (ASSET_CLASSES as readonly string[]).includes(key);

export const sectorLabel = (t: TFunction, key: string) => (isSector(key) ? t(`exposure.sectorNames.${key}`) : key);

/** "Dollaro statunitense (USD)": Intl's name, capitalised, and the code people know it by. */
function currencyLabel(code: string, locale: AppLocale) {
    const name = currencyName(code, locale);
    return name === code ? code : `${name.charAt(0).toLocaleUpperCase(locale)}${name.slice(1)} (${code})`;
}

/** The name of a breakdown row: a country, region, sector (or non-equity asset class) or currency; Other; Unclassified. */
export function sliceLabel(t: TFunction, locale: AppLocale, dimension: ExposureDimension, key: string): string {
    if (key === OTHER_SLICE) return t('analysis.breakdown.other');
    if (key === UNCLASSIFIED_ROW) return t('analysis.breakdown.unclassified');
    switch (dimension) {
        case 'COUNTRY':
            return countryName(key, locale);
        case 'REGION':
            return isRegion(key) ? t(`exposure.regions.${key}`) : key;
        case 'SECTOR': {
            if (key.startsWith(ASSET_CLASS_PREFIX)) {
                const assetClass = key.slice(ASSET_CLASS_PREFIX.length);
                if (isAssetClass(assetClass)) return t('analysis.breakdown.assetClass', { name: t(`assetClasses.${assetClass}`) });
            }
            return sectorLabel(t, key);
        }
        case 'CURRENCY':
            return currencyLabel(key, locale);
    }
}

/** A row's colour: its slot for the largest named slices; greys (theme.ts) for the small ones, Other and Unclassified. */
export function sliceColor(row: BreakdownRow): string {
    if (row.slot != null) return viz(row.slot);
    if (row.kind === 'other') return 'var(--maney-slice-other)';
    if (row.kind === 'unclassified') return 'var(--maney-slice-unclassified)';
    return 'var(--maney-slice-small)';
}
