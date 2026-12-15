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

    /** The usual treatment of an asset class: commodities are held through ETCs, everything else through funds. */
    public static TaxTreatment defaultFor(AssetClass assetClass) {
        return assetClass == AssetClass.COMMODITY ? OTHER : FUND;
    }
}
