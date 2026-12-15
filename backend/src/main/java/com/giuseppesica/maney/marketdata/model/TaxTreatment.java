package com.giuseppesica.maney.marketdata.model;

/**
 * How Italian tax treats an instrument's gains and losses (docs/phase-3-investments.md, "Estimated tax").
 * <ul>
 *   <li>{@code FUND}: funds and ETFs (UCITS). Gains are redditi di capitale, taxed position by position and never
 *       reduced by losses; losses are redditi diversi.</li>
 *   <li>{@code OTHER}: ETCs, shares, certificates. Gains and losses are redditi diversi: losses (of any instrument)
 *       offset these gains.</li>
 * </ul>
 */
public enum TaxTreatment {
    FUND,
    OTHER;

    /**
     * The usual treatment of an asset class when the product is unknown: commodities are held through ETCs, and an
     * instrument of no known class (a share or certificate known only by its listing) is no fund; equity, bonds and
     * money market are held through funds.
     */
    public static TaxTreatment defaultFor(AssetClass assetClass) {
        return assetClass == AssetClass.COMMODITY || assetClass == AssetClass.OTHER ? OTHER : FUND;
    }

    /**
     * The usual treatment of a product: only ETFs are {@code FUND}; ETCs, ETNs, shares and other products are
     * {@code OTHER}; an unknown product goes by its asset class.
     */
    public static TaxTreatment defaultFor(ProductType productType, AssetClass assetClass) {
        if (productType == null) {
            return defaultFor(assetClass);
        }
        return switch (productType) {
            case ETC, ETN, STOCK, OTHER -> OTHER;
            case ETF -> FUND;
        };
    }
}
