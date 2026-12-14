package com.giuseppesica.maney.marketdata.service;

import static com.giuseppesica.maney.marketdata.service.YahooPriceProviderTest.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The Invesco reader against a trimmed copy of a real page and the real answers of its API, and its data URL rules. */
class InvescoExposureSourceTest {

    private static final String DATA = "https://dng-api.invesco.com/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7"
            + "/weightedHoldings/fund?idType=isin&breakdown=";
    private static final String SETTINGS = "&productCode=ETF&replicationMethod=Physical&assetType=Equity";

    private final InvescoExposureSource source = new InvescoExposureSource();
    private final SourceRef ref = new SourceRef(ExposureIssuer.INVESCO, "uk", "invesco-ftse-all-world-ucits-etf-acc");
    private final String page = fixture("invesco-ftse-all-world.html");
    private final String countries = fixture("invesco-ftse-all-world-country.json");
    private final String sectors = fixture("invesco-ftse-all-world-sector.json");

    @Test
    void asksTheApiForTheFundLevelChartsOfThePageCountriesFirst() {
        // The page lists the fund's sector chart before its country chart, and index charts that are hidden.
        assertThat(source.dataUrls(page, ref))
                .containsExactly(URI.create(DATA + "country" + SETTINGS), URI.create(DATA + "sector" + SETTINGS));
        assertThat(source.dataUrls(page, ref)).allMatch(source::isDataUrl);
        assertThat(source.browserUserAgent()).isFalse();
    }

    @Test
    void readsTheTopCountriesAndTheGicsSectors() {
        FetchedExposure read = source.read(page, List.of(countries, sectors), ref);

        assertThat(read.isin()).isEqualTo("IE000716YHJ7");
        assertThat(read.countries().problem()).isNull();
        assertThat(read.countries().asOf()).isEqualTo(LocalDate.of(2026, 12, 11));
        // Nine countries; "Other" (14.15) stays unclassified. Camel case names: UnitedStates, SouthKorea...
        assertThat(read.countries().weights())
                .hasSize(9)
                .containsEntry("US", new BigDecimal("62.83"))
                .containsEntry("GB", new BigDecimal("2.94"))
                .containsEntry("KR", new BigDecimal("2.08"))
                .containsEntry("CH", new BigDecimal("1.93"));
        assertThat(sum(read.countries().weights())).isEqualByComparingTo("85.85");

        assertThat(read.sectors().problem()).isNull();
        assertThat(read.sectors().asOf()).isEqualTo(LocalDate.of(2026, 12, 11));
        assertThat(read.sectors().weights())
                .hasSize(9)
                .containsEntry("INFORMATION_TECHNOLOGY", new BigDecimal("27.94"))
                .containsEntry("HEALTH_CARE", new BigDecimal("9.52"))
                .containsEntry("COMMUNICATION_SERVICES", new BigDecimal("7.54"));
        assertThat(sum(read.sectors().weights())).isEqualByComparingTo("95.45");
    }

    @Test
    void anAnswerAboutAnotherFundOrWithAnUnknownLabelFailsOnlyItsDimension() {
        String otherFund = countries.replace("IE000716YHJ7", "IE00B4L5Y983");
        FetchedExposure read = source.read(page, List.of(otherFund, sectors), ref);
        assertThat(read.countries().problem()).contains("another fund");
        assertThat(read.sectors().problem()).isNull();

        String unknown = sectors.replace("\"energy\"", "\"spaceMining\"");
        assertThat(source.read(page, List.of(countries, unknown), ref).sectors().problem())
                .isEqualTo("Unknown sector on the Invesco page: spaceMining");

        assertThat(source.read(page, List.of(countries, "not json"), ref)
                        .sectors()
                        .problem())
                .contains("could not be read");

        // A failed request (null) fails only its dimension: a bond fund, whose sectors are ignored, keeps its
        // countries.
        FetchedExposure sectorRequestFailed = source.read(page, Arrays.asList(countries, null), ref);
        assertThat(sectorRequestFailed.countries().weights()).hasSize(9);
        assertThat(sectorRequestFailed.sectors().problem()).isEqualTo("The Invesco sector weights could not be loaded");
    }

    @Test
    void aPageWithoutWeightsChartsAsksForNothingAndHasNoWeights() {
        // Like the gold ETC's page: the fund's metadata, no country or sector chart.
        String noCharts = page.replace("weightedHoldings", "collaterals");

        assertThat(source.dataUrls(noCharts, ref)).isEmpty();
        assertThatThrownBy(() -> source.read(noCharts, List.of(), ref))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The Invesco page has no country or sector weights");
    }

    @Test
    void pagesThatAreNotAFundPageAreRefused() {
        assertThatThrownBy(() -> source.dataUrls("<html><body>Invesco</body></html>", ref))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessageContaining("no fund data");
        assertThatThrownBy(() -> source.dataUrls("<div data-model-json=\"{&#34;id\"></div>", ref))
                .hasMessage("The Invesco page could not be read");
        assertThatThrownBy(() -> source.dataUrls(page.replace("IE000716YHJ7", "IE0007"), ref))
                .hasMessageContaining("No ISIN");
        assertThatThrownBy(() -> source.dataUrls(page.replace("en_GB", "en_GB/../x"), ref))
                .hasMessage("The Invesco page has no valid locale");
        assertThatThrownBy(() -> source.read(page, List.of(countries), ref))
                .hasMessage("The Invesco data did not all arrive");
        assertThatThrownBy(() -> source.read(page, ref)).hasMessage("Invesco pages are read with their data");
    }

    @Test
    void chartSettingsThatAreNotPlainWordsAreLeftOut() {
        String injected = page.replace("assetType=Equity", "assetType=Equity%26x");

        assertThat(source.dataUrls(injected, ref))
                .first()
                .isEqualTo(URI.create(DATA + "country&productCode=ETF&replicationMethod=Physical"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://dng-api.invesco.com/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7/weightedHoldings/fund"
                        + "?idType=isin&breakdown=country",
                "https://evil.test/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7/weightedHoldings/fund"
                        + "?idType=isin&breakdown=country",
                "https://dng-api.invesco.com:443/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7/weightedHoldings/fund"
                        + "?idType=isin&breakdown=country",
                "https://dng-api.invesco.com/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7/holdings"
                        + "?idType=isin&breakdown=country",
                "https://dng-api.invesco.com/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7/weightedHoldings/fund",
                "https://dng-api.invesco.com/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7/weightedHoldings/fund"
                        + "?idType=isin&breakdown=currency",
                "https://dng-api.invesco.com/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7/weightedHoldings/fund"
                        + "?idType=isin&breakdown=country&x=y",
                "https://dng-api.invesco.com/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7/weightedHoldings/fund"
                        + "?idType=isin&breakdown=country#f",
                "https://www.invesco.com/uk/en/financial-products/etfs/invesco-ftse-all-world-ucits-etf-acc.html"
            })
    void onlyItsOwnDataRequestsAreDataUrls(String url) {
        assertThat(source.isDataUrl(URI.create(url))).isFalse();
    }

    @Test
    void camelCaseLabelsAreSplitIntoWords() {
        assertThat(InvescoExposureSource.words("UnitedStates")).isEqualTo("United States");
        assertThat(InvescoExposureSource.words("informationTechnology")).isEqualTo("information Technology");
        assertThat(InvescoExposureSource.words("Japan")).isEqualTo("Japan");
    }

    private static BigDecimal sum(Map<String, BigDecimal> weights) {
        return weights.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
