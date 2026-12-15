package com.giuseppesica.maney.marketdata.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TaxTreatmentTest {

    @Test
    void onlyEtfsAreFundsAndAnUnknownProductFollowsItsAssetClass() {
        assertThat(TaxTreatment.defaultFor(ProductType.ETC, AssetClass.COMMODITY))
                .isEqualTo(TaxTreatment.OTHER);
        assertThat(TaxTreatment.defaultFor(ProductType.ETN, AssetClass.EQUITY)).isEqualTo(TaxTreatment.OTHER);
        assertThat(TaxTreatment.defaultFor(ProductType.STOCK, AssetClass.EQUITY))
                .isEqualTo(TaxTreatment.OTHER);
        assertThat(TaxTreatment.defaultFor(ProductType.ETF, AssetClass.COMMODITY))
                .isEqualTo(TaxTreatment.FUND);
        assertThat(TaxTreatment.defaultFor(ProductType.OTHER, AssetClass.COMMODITY))
                .isEqualTo(TaxTreatment.OTHER);
        assertThat(TaxTreatment.defaultFor(ProductType.OTHER, AssetClass.EQUITY))
                .isEqualTo(TaxTreatment.OTHER);
        assertThat(TaxTreatment.defaultFor(null, AssetClass.BOND)).isEqualTo(TaxTreatment.FUND);
        assertThat(TaxTreatment.defaultFor(null, AssetClass.EQUITY)).isEqualTo(TaxTreatment.FUND);
        // Nothing known about it (a share found only by its listing): no fund.
        assertThat(TaxTreatment.defaultFor(null, AssetClass.OTHER)).isEqualTo(TaxTreatment.OTHER);
    }
}
