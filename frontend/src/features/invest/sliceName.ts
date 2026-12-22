import { useTranslation } from 'react-i18next';
import { SECTORS, REGIONS, type ExposureDimension, type Region, type Sector } from '../../types/analysis';
import { ASSET_CLASS_KEYS } from '../../types/planning';
import type { AssetClass } from '../../types/investments';
import { UNCLASSIFIED_ROW, type BreakdownRow } from '../../utils/analysis';
import { countryName, currencyName } from '../../utils/countries';
import { useFormat } from '../../utils/format';

/** The name of a slice in words: a country, a region, a sector (or the asset class of what isn't a share), a currency. */
export function useSliceName(dimension: ExposureDimension): (row: Pick<BreakdownRow, 'key' | 'kind'>) => string {
    const { t } = useTranslation();
    const { locale } = useFormat();
    return ({ key, kind }) => {
        if (key === UNCLASSIFIED_ROW || kind === 'unclassified') return t('analysis.breakdown.unclassified');
        if (kind === 'other') return t('analysis.breakdown.other');
        if (dimension === 'COUNTRY') return countryName(key, locale);
        if (dimension === 'CURRENCY') {
            const name = currencyName(key, locale);
            return name.charAt(0).toLocaleUpperCase(locale) + name.slice(1);
        }
        if (dimension === 'REGION') return REGIONS.includes(key as Region) ? t(`exposure.regions.${key as Exclude<Region, 'OTHER'>}`) : key;
        if (SECTORS.includes(key as Sector)) return t(`exposure.sectorNames.${key as Sector}`);
        // What isn't a share counts under its asset class: "ASSET_CLASS_BOND".
        const assetClass = key.replace(/^ASSET_CLASS_/, '') as AssetClass;
        return ASSET_CLASS_KEYS.includes(assetClass) ? t('analysis.breakdown.assetClass', { name: t(`assetClasses.${assetClass}`) }) : key;
    };
}
