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

/** The Vanguard page parser against a trimmed copy of a real page (and a bond page built from it), and its URL rules. */
class VanguardExposureSourceTest {

    private final VanguardExposureSource source = new VanguardExposureSource();
    private final SourceRef vwce = new SourceRef(
            ExposureIssuer.VANGUARD, "professional/equity/9679", "ftse-all-world-ucits-etf-usd-accumulating");

    @Test
    void readsCountriesFromTheTableByNameAndSectorsByIcbCode() {
        FetchedExposure page = source.read(fixture("vanguard-vwce-equity.html"), vwce);

        assertThat(page.isin()).isEqualTo("IE00BK5BQT80");
        assertThat(page.countries().problem()).isNull();
        assertThat(page.countries().asOf()).isEqualTo(LocalDate.of(2026, 10, 31));
        // The top 15 countries; "United States of America", "South Korea" and "Taiwan" through the aliases. The
        // holdings table below (Apple Inc...) is not read.
        assertThat(page.countries().weights())
                .hasSize(15)
                .containsEntry("US", new BigDecimal("62.83"))
                .containsEntry("KR", new BigDecimal("2.25"))
                .containsEntry("TW", new BigDecimal("3.31"))
                .containsEntry("IT", new BigDecimal("0.73"));
        assertThat(sum(page.countries().weights())).isEqualByComparingTo("94.55");

        assertThat(page.sectors().problem()).isNull();
        assertThat(page.sectors().asOf()).isEqualTo(LocalDate.of(2026, 10, 31));
        // ICB: Technology → information technology, Telecommunications → communication services, Basic Materials →
        // materials; "Other" (32201) skipped.
        assertThat(page.sectors().weights())
                .hasSize(11)
                .containsEntry("INFORMATION_TECHNOLOGY", new BigDecimal("33.47333"))
                .containsEntry("COMMUNICATION_SERVICES", new BigDecimal("3.18238"))
                .containsEntry("MATERIALS", new BigDecimal("3.11977"));
        assertThat(sum(page.sectors().weights())).isEqualByComparingTo("99.98277");
    }

    @Test
    void readsABondPageWhoseSectorsAreNotIcb() {
        SourceRef veur = new SourceRef(
                ExposureIssuer.VANGUARD,
                "professional/bond/9488",
                "eur-eurozone-government-bond-ucits-etf-eur-distributing");
        FetchedExposure page = source.read(fixture("vanguard-veur-bond.html"), veur);

        assertThat(page.isin()).isEqualTo("IE00BH04GL39");
        assertThat(page.countries().asOf()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(page.countries().weights()).hasSize(10).containsEntry("FR", new BigDecimal("26.41"));
        // Bond sectors do not map; the service ignores sectors of non-equity funds, so this fails nothing there.
        assertThat(page.sectors().problem()).isEqualTo("Unknown sector on the Vanguard page: Treasury/Federal (TSY)");
    }

    @Test
    void theEmptyTemplatePageHasNoData() {
        assertThatThrownBy(() -> source.read(fixture("vanguard-no-data.html"), vwce))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessageStartingWith("No ISIN on the Vanguard page");
        String withIsin = fixture("vanguard-no-data.html")
                .replace("</head>", "<meta name=\"isin\" content=\"IE00BH04GL39\"></head>");
        assertThatThrownBy(() -> source.read(withIsin, vwce))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The Vanguard page has no country or sector weights");
    }

    @Test
    void garbageFailsCleanly() {
        assertThatThrownBy(() -> source.read("", vwce)).isInstanceOf(ExposureFetchException.class);
        String broken = "<meta name=\"isin\" content=\"IE00BK5BQT80\">"
                + "<script id=\"serverApp-state\" type=\"application/json\">{\"a\":[</script>";
        FetchedExposure page = source.read(broken, vwce);
        assertThat(page.sectors().problem()).isEqualTo("The Vanguard page data cannot be read");
        assertThat(page.countries().isEmpty()).isTrue();
    }

    @Test
    void anUnknownCountryOrSectorCodeFailsTheDimensionNamingIt() {
        String page = fixture("vanguard-vwce-equity.html")
                .replace("scope=\"row\">Spain</th>", "scope=\"row\">Atlantis</th>")
                .replace("\"sectorCode\":\"65\"", "\"sectorCode\":\"99\"");
        FetchedExposure fetched = source.read(page, vwce);
        assertThat(fetched.countries().problem()).isEqualTo("Unknown country on the Vanguard page: Atlantis");
        assertThat(fetched.sectors().problem()).isEqualTo("Unknown sector on the Vanguard page: Utilities (99)");
    }

    @Test
    void britishDatesParse() {
        assertThat(VanguardExposureSource.parseDate("30 Sept 2026")).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(VanguardExposureSource.parseDate("30 Sep 2026")).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(VanguardExposureSource.parseDate("1 June 2026")).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(VanguardExposureSource.parseDate("31 oct 2026")).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(VanguardExposureSource.parseDate("yesterday")).isNull();
    }

    @Test
    void urlsAreRebuiltFromTheParts() {
        assertThat(
                        source.parse(
                                URI.create(
                                        "https://www.vanguard.co.uk/professional/product/etf/equity/9679/ftse-all-world-ucits-etf-usd-accumulating?intcmp=x")))
                .contains(vwce);
        assertThat(source.url(vwce))
                .hasToString(
                        "https://www.vanguard.co.uk/professional/product/etf/equity/9679/ftse-all-world-ucits-etf-usd-accumulating");
        assertThat(source.parse(URI.create("https://www.vanguard.co.uk/professional/product/mf/equity/9679/x")))
                .isEmpty();
        assertThatThrownBy(() -> source.url(new SourceRef(ExposureIssuer.VANGUARD, "institutional/equity/1", "x")))
                .isInstanceOf(ExposureFetchException.class);
    }

    private static BigDecimal sum(Map<String, BigDecimal> weights) {
        return weights.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
