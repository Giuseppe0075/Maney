package com.giuseppesica.maney.marketdata.service;

import static com.giuseppesica.maney.marketdata.service.YahooPriceProviderTest.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The iShares page parser against trimmed copies of real pages, and its URL rules. */
class IsharesExposureSourceTest {

    private final IsharesExposureSource source = new IsharesExposureSource();
    private final SourceRef iwda =
            new SourceRef(ExposureIssuer.ISHARES, "uk/individual/251882", "ishares-core-msci-world-ucits-etf-swda");

    @Test
    void readsTheEnglishPageCountriesByCodeAndSectorsByGicsName() {
        FetchedExposure page = source.read(fixture("ishares-iwda-en.html"), iwda);

        assertThat(page.isin()).isEqualTo("IE00B4L5Y983");
        assertThat(page.countries().problem()).isNull();
        assertThat(page.countries().asOf()).isEqualTo(LocalDate.of(2026, 12, 10));
        // Cash/derivatives (CASHD_C) and "Other" (OTHR) are skipped; fund weights, never net.
        assertThat(page.countries().weights())
                .containsOnlyKeys("US", "JP", "GB", "CA", "FR", "CH", "DE", "AU", "NL", "ES")
                .containsEntry("US", new BigDecimal("72"))
                .containsEntry("JP", new BigDecimal("5.74"))
                .containsEntry("ES", new BigDecimal("0.94"));
        assertThat(sum(page.countries().weights())).isEqualByComparingTo("95.50");

        assertThat(page.sectors().problem()).isNull();
        assertThat(page.sectors().asOf()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(page.sectors().weights())
                .hasSize(11)
                .containsEntry("INFORMATION_TECHNOLOGY", new BigDecimal("27.15"))
                .containsEntry("COMMUNICATION_SERVICES", new BigDecimal("7.78")) // "Communication"
                .containsEntry("REAL_ESTATE", new BigDecimal("1.6"));
        assertThat(sum(page.sectors().weights())).isEqualByComparingTo("99.69");
    }

    @Test
    void readsAnotherFundsPageWithItsOwnIsin() {
        SourceRef eimi = new SourceRef(
                ExposureIssuer.ISHARES, "uk/individual/264659", "ishares-core-msci-em-imi-ucits-etf-eimi");
        FetchedExposure page = source.read(fixture("ishares-eimi-en.html"), eimi);

        assertThat(page.isin()).isEqualTo("IE00BKM4GZ66");
        // "Korea (South)" maps by its code; the float noise of "Other" (7.7299999999999995) is skipped with it.
        assertThat(page.countries().weights())
                .containsOnlyKeys("TW", "CN", "KR", "IN", "BR", "ZA", "SA", "MX", "AE", "PL")
                .containsEntry("KR", new BigDecimal("18.47"));
        // The 0 "Other" sector row is skipped.
        assertThat(page.sectors().weights())
                .hasSize(11)
                .containsEntry("INFORMATION_TECHNOLOGY", new BigDecimal("36.35"));
    }

    @Test
    void theItalianPageIsRefusedAtParseAndItsTranslatedSectorsWouldNotMap() {
        assertThat(
                        source.parse(
                                URI.create(
                                        "https://www.ishares.com/it/investitori-privati/it/prodotti/251882/ishares-core-msci-world-ucits-etf-swda")))
                .isEmpty();

        FetchedExposure page = source.read(fixture("ishares-iwda-it.html"), iwda);
        assertThat(page.isin()).isEqualTo("IE00B4L5Y983");
        assertThat(page.sectors().problem()).isEqualTo("Unknown sector on the iShares page: IT");
    }

    @Test
    void aPageWithoutExposureDataOrIsinFails() {
        String noData = "<html><body><span class=\"fund-isin\">ISIN: IE00B4L5Y983</span>"
                + "<div data-componentname=\"keyFundFacts\"><walrus-render-on-client componentprops=\"{}\">"
                + "</walrus-render-on-client></div></body></html>";
        assertThatThrownBy(() -> source.read(noData, iwda))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("No exposure data on the iShares page");

        String emptyComponent = "<span>ISIN: IE00B4L5Y983</span><div data-componentname=\"exposureBreakdowns\">"
                + "<walrus-render-on-client componentprops=\"{&quot;componentId&quot;:&quot;exposureBreakdowns&quot;,"
                + "&quot;containersByNameMap&quot;:{}}\"></walrus-render-on-client></div>";
        assertThatThrownBy(() -> source.read(emptyComponent, iwda))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The iShares page has no country or sector weights");

        assertThatThrownBy(() -> source.read(fixture("ishares-iwda-en.html").replace("ISIN: ", "ISIN "), iwda))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessageStartingWith("No ISIN on the iShares page");
        assertThatThrownBy(() -> source.read(fixture("google-finance-vall-lon.html"), iwda))
                .isInstanceOf(ExposureFetchException.class);
    }

    @Test
    void garbageFailsCleanly() {
        assertThatThrownBy(() -> source.read("", iwda)).isInstanceOf(ExposureFetchException.class);
        assertThatThrownBy(() -> source.read("\u0000ÿ not html at all {[", iwda))
                .isInstanceOf(ExposureFetchException.class);
        String broken = "<span>ISIN: IE00B4L5Y983</span><div data-componentname=\"exposureBreakdowns\">"
                + "<walrus-render-on-client componentprops=\"{&quot;componentId&quot;:[\"></walrus-render-on-client>";
        assertThatThrownBy(() -> source.read(broken, iwda))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The iShares exposure data cannot be read");
    }

    @Test
    void anUnknownCountryCodeFailsTheDimensionNamingIt() {
        String page = fixture("ishares-iwda-en.html").replace("&quot;NL&quot;", "&quot;ZZ&quot;");
        FetchedExposure fetched = source.read(page, iwda);
        assertThat(fetched.countries().problem()).isEqualTo("Unknown country on the iShares page: Netherlands (ZZ)");
        assertThat(fetched.sectors().problem()).isNull();
    }

    @Test
    void urlsAreRebuiltFromTheParts() {
        assertThat(
                        source.parse(
                                URI.create(
                                        "https://www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf-swda/?switchLocale=y#tab")))
                .contains(iwda);
        assertThat(source.url(iwda))
                .hasToString(
                        "https://www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf-swda");
        assertThatThrownBy(() -> source.url(new SourceRef(ExposureIssuer.ISHARES, "uk/../etc/1", "x")))
                .isInstanceOf(ExposureFetchException.class);
        assertThat(ExposureSource.canonicalUrl(new SourceRef(ExposureIssuer.ISHARES, "uk/individual/1", "a b")))
                .isEmpty();
        assertThat(source.url(new SourceRef(ExposureIssuer.ISHARES, "it/investitori-privati/251882", "x")))
                .hasToString("https://www.ishares.com/it/investitori-privati/en/products/251882/x");
    }

    private static BigDecimal sum(Map<String, BigDecimal> weights) {
        return weights.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
