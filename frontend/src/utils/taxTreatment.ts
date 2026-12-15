import type { AssetClass, TaxTreatment } from '../types/investments';

export const TAX_TREATMENTS: readonly TaxTreatment[] = ['FUND', 'OTHER'];

/** What the backend assumes when a new instrument comes without one: commodities are ETCs, everything else a fund/ETF. */
export function defaultTaxTreatment(assetClass: AssetClass): TaxTreatment {
    return assetClass === 'COMMODITY' ? 'OTHER' : 'FUND';
}

/** The form's value: the one the user picked (or the stored one), otherwise the default for the asset class. */
export function effectiveTaxTreatment(picked: TaxTreatment | null, assetClass: AssetClass): TaxTreatment {
    return picked ?? defaultTaxTreatment(assetClass);
}
