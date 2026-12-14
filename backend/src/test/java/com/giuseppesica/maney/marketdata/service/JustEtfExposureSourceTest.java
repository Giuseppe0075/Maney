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

/** The justETF reader against trimmed copies of real profiles and the real answers of their "Show more" requests. */
class JustEtfExposureSourceTest {

    private final JustEtfExposureSource source = new JustEtfExposureSource();
    private final SourceRef cspx = JustEtfExposureSource.refOf("IE00B5BMR087");
    private final SourceRef eimi = JustEtfExposureSource.refOf("IE00BKM4GZ66");

    @Test
    void readsTheCountriesFromThePageAndTheWholeSectorListFromShowMore() {
        String page = fixture("justetf-cspx.html");
        // Three countries fit on the page: only the sectors have a "Show more".
        assertThat(source.dataUrls(page, cspx))
                .containsExactly(URI.create("https://www.justetf.com/en/etf-profile.html"
                        + "?0-1.0-holdingsSection-sectors-loadMoreSectors&isin=IE00B5BMR087&_wicket=1"));
        assertThat(source.dataUrls(page, cspx)).allMatch(source::isDataUrl);

        FetchedExposure read = source.read(page, List.of(fixture("justetf-cspx-sectors.xml")), cspx);

        assertThat(read.isin()).isEqualTo("IE00B5BMR087");
        assertThat(read.countries().asOf()).isEqualTo(LocalDate.of(2026, 10, 30));
        // "Other" (1.46) skipped.
        assertThat(read.countries().weights())
                .containsOnly(Map.entry("US", new BigDecimal("97.33")), Map.entry("IE", new BigDecimal("1.21")));
        assertThat(read.sectors().problem()).isNull();
        // justETF's classification mapped to the nearest GICS sector, some merged: Consumer Cyclicals and Consumer
        // Services are consumer discretionary, Industrials and Business Services industrials.
        assertThat(read.sectors().weights())
                .hasSize(10)
                .containsEntry("INFORMATION_TECHNOLOGY", new BigDecimal("44.04"))
                .containsEntry("CONSUMER_STAPLES", new BigDecimal("9.09"))
                .containsEntry("CONSUMER_DISCRETIONARY", new BigDecimal("5.42"))
                .containsEntry("INDUSTRIALS", new BigDecimal("8.85"))
                .containsEntry("COMMUNICATION_SERVICES", new BigDecimal("0.79"));
        assertThat(sum(read.sectors().weights())).isEqualByComparingTo("99.72");
    }

    @Test
    void bothListsComeFromShowMoreWhenThePageHasBothLinks() {
        String page = fixture("justetf-eimi.html");
        assertThat(source.dataUrls(page, eimi)).hasSize(2).allMatch(source::isDataUrl);

        // The countries request failed (null): only that dimension fails. "Non-Corporate" is skipped.
        FetchedExposure read = source.read(page, Arrays.asList(null, fixture("justetf-eimi-sectors.xml")), eimi);
        assertThat(read.countries().problem()).isEqualTo("The justETF countries could not be loaded");
        assertThat(read.sectors().weights())
                .hasSize(10)
                .containsEntry("INFORMATION_TECHNOLOGY", new BigDecimal("41.90"))
                .containsEntry("MATERIALS", new BigDecimal("7.33"));
        assertThat(sum(read.sectors().weights())).isEqualByComparingTo("99.43");
    }

    @Test
    void unknownLabelsAndBrokenPagesAreReported() {
        String page = fixture("justetf-cspx.html");
        String unknown = fixture("justetf-cspx-sectors.xml").replace(">Utilities<", ">Space Mining<");
        assertThat(source.read(page, List.of(unknown), cspx).sectors().problem())
                .isEqualTo("Unknown sector on the justETF page: Space Mining");

        assertThatThrownBy(() -> source.read("<html>no profile</html>", List.of(), cspx))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessageContaining("No ISIN");
        assertThatThrownBy(() -> source.read(page, List.of(), cspx)).hasMessage("The justETF data did not all arrive");
        String noHoldings = page.replace("tl_etf-holdings_", "x_").replace("loadMoreSectors", "x");
        assertThatThrownBy(() -> source.read(noHoldings, List.of(), cspx))
                .hasMessage("The justETF page has no country or sector weights");
        // A "Show more" of another fund's page is not followed.
        assertThat(source.dataUrls(page.replace("&isin=IE00B5BMR087&_wicket", "&isin=IE00B4L5Y983&_wicket"), cspx))
                .isEmpty();
    }

    @Test
    void sendsManeysNameTheSessionAndTheWicketHeaders() {
        URI data = URI.create("https://www.justetf.com/en/etf-profile.html"
                + "?0-1.0-holdingsSection-sectors-loadMoreSectors&isin=IE00B5BMR087&_wicket=1");
        assertThat(source.browserUserAgent()).isFalse();
        assertThat(source.keepsSession()).isTrue();
        assertThat(source.dataHeaders(data))
                .containsEntry("Wicket-Ajax", "true")
                .containsEntry("Wicket-Ajax-BaseURL", "en/etf-profile.html?isin=IE00B5BMR087");
    }

    @Test
    void profileLinksInAnyLanguageAreStoredByIsin() {
        assertThat(source.parse(URI.create("https://www.justetf.com/it/etf-profile.html?isin=ie00b5bmr087&tab=x")))
                .contains(new SourceRef(ExposureIssuer.JUSTETF, "IE00B5BMR087", "etf-profile"));
        assertThat(source.parse(URI.create("https://www.justetf.com/en-de/etf-profile.html?foo=1&isin=IE00B5BMR087")))
                .contains(cspx);
        assertThat(source.url(cspx)).hasToString("https://www.justetf.com/en/etf-profile.html?isin=IE00B5BMR087");
        assertThat(source.parse(URI.create("https://www.justetf.com/en/etf-profile.html")))
                .isEmpty();
        assertThat(source.parse(URI.create("https://www.justetf.com/en/etf-profile.html?isin=IE00B5BMR08")))
                .isEmpty();
        assertThat(source.parse(URI.create("https://www.justetf.com/en/stock-profile.html?isin=IE00B5BMR087")))
                .isEmpty();
        assertThat(source.parse(URI.create("https://justetf.com/en/etf-profile.html?isin=IE00B5BMR087")))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://www.justetf.com/en/etf-profile.html?isin=IE00B5BMR087",
                "https://www.justetf.com/en/etf-profile.html?0-1.0-holdingsSection-holdings-loadMore&isin=IE00B5BMR087"
                        + "&_wicket=1",
                "https://www.justetf.com/de/etf-profile.html?0-1.0-holdingsSection-sectors-loadMoreSectors"
                        + "&isin=IE00B5BMR087&_wicket=1",
                "https://evil.test/en/etf-profile.html?0-1.0-holdingsSection-sectors-loadMoreSectors"
                        + "&isin=IE00B5BMR087&_wicket=1",
                "https://www.justetf.com/en/etf-profile.html?0-1.0-holdingsSection-sectors-loadMoreSectors"
                        + "&isin=IE00B5BMR087&_wicket=1&x=y",
                "https://www.justetf.com/en/etf-profile.html?0-1.0-holdingsSection-sectors-loadMoreSectors"
                        + "&isin=IE00B5BMR087&_wicket=1#f"
            })
    void onlyItsOwnShowMoreRequestsAreDataUrls(String url) {
        assertThat(source.isDataUrl(URI.create(url))).isFalse();
    }

    private static BigDecimal sum(Map<String, BigDecimal> weights) {
        return weights.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
