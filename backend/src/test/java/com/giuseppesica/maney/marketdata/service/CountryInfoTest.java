package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.marketdata.model.Region;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CountryInfoTest {

    @ParameterizedTest
    @CsvSource({
        "US, NORTH_AMERICA",
        "CA, NORTH_AMERICA",
        "DE, EUROPE",
        "IT, EUROPE",
        "PL, EUROPE",
        "GR, EUROPE",
        "GB, EUROPE",
        "CH, EUROPE",
        "NO, EUROPE",
        "IS, EUROPE",
        "LI, EUROPE",
        "MC, EUROPE",
        "JP, JAPAN",
        "AU, ASIA_PACIFIC_DEVELOPED",
        "NZ, ASIA_PACIFIC_DEVELOPED",
        "HK, ASIA_PACIFIC_DEVELOPED",
        "SG, ASIA_PACIFIC_DEVELOPED",
        "IL, ASIA_PACIFIC_DEVELOPED",
        "CN, EMERGING_MARKETS",
        "TW, EMERGING_MARKETS",
        "KR, EMERGING_MARKETS",
        "IN, EMERGING_MARKETS",
        "BR, EMERGING_MARKETS",
        "ZA, EMERGING_MARKETS",
        "TR, EMERGING_MARKETS",
        "MX, EMERGING_MARKETS"
    })
    void regionFollowsTheMsciSplitWithTheWholeEuInEurope(String country, Region region) {
        assertThat(CountryInfo.region(country)).isEqualTo(region);
    }

    @ParameterizedTest
    @CsvSource({
        "DE, EUR",
        "IT, EUR",
        "FR, EUR",
        "HR, EUR",
        "BG, EUR",
        "MC, EUR",
        "ME, EUR",
        "US, USD",
        "GB, GBP",
        "CH, CHF",
        "JP, JPY",
        "SE, SEK",
        "DK, DKK",
        "PL, PLN",
        "CN, CNY",
        "HK, HKD",
        "AU, AUD",
        "CA, CAD",
        "AQ, OTHER",
        "ZZ, OTHER"
    })
    void currencyIsTheCountrysCurrency(String country, String currency) {
        assertThat(CountryInfo.currency(country)).isEqualTo(currency);
    }

    @Test
    void onlyUpperCaseIsoCodesAreCountries() {
        assertThat(CountryInfo.isCountry("US")).isTrue();
        assertThat(CountryInfo.isCountry("GB")).isTrue();
        assertThat(CountryInfo.isCountry("us")).isFalse();
        assertThat(CountryInfo.isCountry("UK")).isFalse();
        assertThat(CountryInfo.isCountry("XX")).isFalse();
        assertThat(CountryInfo.isCountry("USA")).isFalse();
        assertThat(CountryInfo.isCountry(null)).isFalse();
    }

    @Test
    void everyIsoCountryHasARegionAndACurrency() {
        for (String country : Locale.getISOCountries()) {
            assertThat(CountryInfo.isCountry(country)).isTrue();
            assertThat(CountryInfo.region(country)).isNotNull();
            assertThat(CountryInfo.currency(country)).matches("[A-Z]{3}|OTHER");
        }
    }
}
