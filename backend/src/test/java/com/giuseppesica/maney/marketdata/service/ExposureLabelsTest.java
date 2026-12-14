package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.marketdata.model.Sector;
import org.junit.jupiter.api.Test;

class ExposureLabelsTest {

    @Test
    void countryNamesMapThroughTheJdkAndTheAliases() {
        assertThat(ExposureLabels.countryCode("Japan")).contains("JP");
        assertThat(ExposureLabels.countryCode("  united   KINGDOM ")).contains("GB");
        assertThat(ExposureLabels.countryCode("Netherlands")).contains("NL");
        assertThat(ExposureLabels.countryCode("United States of America")).contains("US");
        assertThat(ExposureLabels.countryCode("South Korea")).contains("KR");
        assertThat(ExposureLabels.countryCode("Korea")).contains("KR");
        assertThat(ExposureLabels.countryCode("Korea (South)")).contains("KR");
        assertThat(ExposureLabels.countryCode("Taiwan")).contains("TW");
        assertThat(ExposureLabels.countryCode("Hong Kong")).contains("HK");
        assertThat(ExposureLabels.countryCode("Czech Republic")).contains("CZ");
        assertThat(ExposureLabels.countryCode("Russia")).contains("RU");
        assertThat(ExposureLabels.countryCode("Turkey")).contains("TR");
        assertThat(ExposureLabels.countryCode("Türkiye")).contains("TR");
        assertThat(ExposureLabels.countryCode("Côte d’Ivoire")).contains("CI");
        assertThat(ExposureLabels.countryCode("Atlantis")).isEmpty();
        assertThat(ExposureLabels.countryCode(null)).isEmpty();
    }

    @Test
    void cashAndOtherRowsAreSkippedNotMapped() {
        assertThat(ExposureLabels.isSkippedCountry("Cash and/or Derivatives")).isTrue();
        assertThat(ExposureLabels.isSkippedCountry("Other")).isTrue();
        assertThat(ExposureLabels.isSkippedCountry("Japan")).isFalse();
        assertThat(ExposureLabels.isSkippedSector("Cash and/or Derivatives")).isTrue();
        assertThat(ExposureLabels.isSkippedSector("other")).isTrue();
        assertThat(ExposureLabels.isSkippedIcbCode("32201")).isTrue();
        assertThat(ExposureLabels.isSkippedIcbCode("10")).isFalse();
    }

    @Test
    void gicsNamesMapOneToOneWithCommunicationForCommunicationServices() {
        assertThat(ExposureLabels.gicsSector("Information Technology")).contains(Sector.INFORMATION_TECHNOLOGY);
        assertThat(ExposureLabels.gicsSector("Communication")).contains(Sector.COMMUNICATION_SERVICES);
        assertThat(ExposureLabels.gicsSector("Communication Services")).contains(Sector.COMMUNICATION_SERVICES);
        assertThat(ExposureLabels.gicsSector("health care")).contains(Sector.HEALTH_CARE);
        assertThat(ExposureLabels.gicsSector("Real Estate")).contains(Sector.REAL_ESTATE);
        assertThat(ExposureLabels.gicsSector("Technology")).isEmpty();
        assertThat(ExposureLabels.gicsSector("Finanziari")).isEmpty();
    }

    @Test
    void icbIndustryCodesMapToTheNearestGicsSector() {
        assertThat(ExposureLabels.icbSector("10")).contains(Sector.INFORMATION_TECHNOLOGY);
        assertThat(ExposureLabels.icbSector("15")).contains(Sector.COMMUNICATION_SERVICES);
        assertThat(ExposureLabels.icbSector("20")).contains(Sector.HEALTH_CARE);
        assertThat(ExposureLabels.icbSector("30")).contains(Sector.FINANCIALS);
        assertThat(ExposureLabels.icbSector("35")).contains(Sector.REAL_ESTATE);
        assertThat(ExposureLabels.icbSector("40")).contains(Sector.CONSUMER_DISCRETIONARY);
        assertThat(ExposureLabels.icbSector("45")).contains(Sector.CONSUMER_STAPLES);
        assertThat(ExposureLabels.icbSector("50")).contains(Sector.INDUSTRIALS);
        assertThat(ExposureLabels.icbSector("55")).contains(Sector.MATERIALS);
        assertThat(ExposureLabels.icbSector("60")).contains(Sector.ENERGY);
        assertThat(ExposureLabels.icbSector("65")).contains(Sector.UTILITIES);
        assertThat(ExposureLabels.icbSector("32201")).isEmpty();
        assertThat(ExposureLabels.icbSector("TSY")).isEmpty();
    }
}
