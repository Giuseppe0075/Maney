package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Pasted links: the union of the sources' rules, and everything else refused with EXPOSURE_SOURCE_URL. */
class ExposureSourceUrlTest {

    private static final List<ExposureSource> SOURCES =
            List.of(new IsharesExposureSource(), new VanguardExposureSource(), new InvescoExposureSource());
    private static final String ISHARES =
            "https://www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf";
    private static final String VANGUARD =
            "https://www.vanguard.co.uk/professional/product/etf/equity/9679/ftse-all-world-ucits-etf-usd-accumulating";

    private static SourceRef parse(String url) {
        return ExposureSourceService.parse(SOURCES, url);
    }

    @Test
    void englishProductPagesOfBothIssuersAreAccepted() {
        assertThat(parse(ISHARES))
                .isEqualTo(new SourceRef(
                        ExposureIssuer.ISHARES, "uk/individual/251882", "ishares-core-msci-world-ucits-etf"));
        assertThat(parse(VANGUARD))
                .isEqualTo(new SourceRef(
                        ExposureIssuer.VANGUARD,
                        "professional/equity/9679",
                        "ftse-all-world-ucits-etf-usd-accumulating"));
        // English pages of a site whose audience is hyphenated.
        assertThat(parse("https://www.ishares.com/it/investitori-privati/en/products/251882/ishares-core-msci-world"))
                .isEqualTo(new SourceRef(
                        ExposureIssuer.ISHARES, "it/investitori-privati/251882", "ishares-core-msci-world"));
        assertThat(parse("https://www.ishares.com/ch/professional-investors/en/products/251882/x"))
                .isEqualTo(new SourceRef(ExposureIssuer.ISHARES, "ch/professional-investors/251882", "x"));
        assertThat(parse("https://www.vanguard.co.uk/personal/product/etf/bond/9488/eur-eurozone-government-bond"))
                .isEqualTo(
                        new SourceRef(ExposureIssuer.VANGUARD, "personal/bond/9488", "eur-eurozone-government-bond"));
        // Invesco: the site's country and the page name; any English site.
        assertThat(
                        parse(
                                "https://www.invesco.com/uk/en/financial-products/etfs/invesco-ftse-all-world-ucits-etf-acc.html"))
                .isEqualTo(new SourceRef(ExposureIssuer.INVESCO, "uk", "invesco-ftse-all-world-ucits-etf-acc"));
        assertThat(
                        parse(
                                "https://www.invesco.com/ie/en/financial-products/etfs/invesco-sp-500-ucits-etf-acc.html?x=1#y"))
                .isEqualTo(new SourceRef(ExposureIssuer.INVESCO, "ie", "invesco-sp-500-ucits-etf-acc"));
        assertThat(new InvescoExposureSource().url(new SourceRef(ExposureIssuer.INVESCO, "uk", "x")))
                .hasToString("https://www.invesco.com/uk/en/financial-products/etfs/x.html");
        // Newer Vanguard funds have a letter before the number.
        assertThat(
                        parse(
                                "https://www.vanguard.co.uk/professional/product/etf/equity/E161/ftse-global-all-cap-ucits-etf-usd-acc"))
                .isEqualTo(new SourceRef(
                        ExposureIssuer.VANGUARD, "professional/equity/E161", "ftse-global-all-cap-ucits-etf-usd-acc"));
        assertThat(new VanguardExposureSource()
                        .url(parse("https://www.vanguard.co.uk/professional/product/etf/equity/E161/x")))
                .hasToString("https://www.vanguard.co.uk/professional/product/etf/equity/E161/x");
    }

    @Test
    void queryFragmentTrailingSlashSurroundingSpacesAndHostCaseAreIgnored() {
        SourceRef expected = parse(ISHARES);
        assertThat(parse(ISHARES + "?switchLocale=y&siteEntryPassthrough=true")).isEqualTo(expected);
        assertThat(parse(ISHARES + "#/?productView=etf")).isEqualTo(expected);
        assertThat(parse(ISHARES + "/")).isEqualTo(expected);
        assertThat(parse("  " + ISHARES + " \n")).isEqualTo(expected);
        assertThat(parse(ISHARES.replace("www.ishares.com", "WWW.iShares.COM"))).isEqualTo(expected);
        assertThat(parse(ISHARES.replace("https:", "HTTPS:"))).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // plain http
                "http://www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                // other hosts and look-alikes
                "https://ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "https://www.blackrock.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "https://www.ishares.com.evil.test/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "https://evil-www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "https://www.ishares.com./uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "https://www.vanguard.co.uk.evil.test/professional/product/etf/equity/9679/ftse-all-world",
                "https://www.vanguard.ie/professional/product/etf/equity/9679/ftse-all-world",
                // userinfo and ports, even the default or an empty one
                "https://user@www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "https://www.ishares.com@evil.test/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "https://www.ishares.com:443/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "https://www.ishares.com:8443/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "https://www.ishares.com:/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                // other paths: localized, missing slug, extra segments, encoded characters, traversal, other products
                "https://www.ishares.com/it/investitori-privati/it/prodotti/251882/ishares-core-msci-world-ucits-etf",
                "https://www.ishares.com/de/privatanleger/de/produkte/251882/ishares-core-msci-world-ucits-etf",
                "https://www.ishares.com/it/investitori-privati/it/products/251882/ishares-core-msci-world",
                // malformed or overlong hyphenated audiences
                "https://www.ishares.com/it/-investitori/en/products/251882/x",
                "https://www.ishares.com/it/investitori-/en/products/251882/x",
                "https://www.ishares.com/it/investitori--privati/en/products/251882/x",
                "https://www.ishares.com/it/abcdefghij-abcdefghij-abcdefghij-abcdefghij/en/products/251882/x",
                "https://www.ishares.com/uk/individual/en/products/251882",
                "https://www.ishares.com/uk/individual/en/products/251882/",
                "https://www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf/holdings",
                "https://www.ishares.com/uk/individual/en/products/251882/ishares%2Fcore",
                "https://www.ishares.com/uk/individual/en/products/251882/../../../../etc/passwd",
                "https://www.ishares.com/uk/individual/en/products/251882/iShares-Core",
                "https://www.ishares.com/us/products/239726/ishares-core-sp-500-etf",
                "https://www.vanguard.co.uk/professional/product/etf/equity/9679",
                "https://www.vanguard.co.uk/professional/product/mf/equity/9679/ftse-all-world",
                "https://www.vanguard.co.uk/institutional/product/etf/equity/9679/ftse-all-world",
                "https://www.vanguard.co.uk/professional/product/etf/equity/abc/ftse-all-world",
                // Invesco: other languages, hosts and paths
                "https://www.invesco.com/it/it/financial-products/etfs/invesco-ftse-all-world-ucits-etf-acc.html",
                "https://www.invesco.com/uk/en/financial-products/etfs/invesco-ftse-all-world-ucits-etf-acc",
                "https://www.invesco.com/uk/en/financial-products/etfs.html",
                "https://www.invesco.com/uk/en/financial-products/mutual-funds/x.html",
                "https://www.invesco.com/uk/en/financial-products/etfs/a/b.html",
                "https://www.invesco.com/uk/en/financial-products/etfs/Invesco-ETF.html",
                "https://www.invesco.com.evil.test/uk/en/financial-products/etfs/x.html",
                "https://invesco.com/uk/en/financial-products/etfs/x.html",
                "https://dng-api.invesco.com/uk/en/financial-products/etfs/x.html",
                "https://etf.invesco.com/gb/private/en/product/invesco-physical-gold-etc",
                // not URLs at all
                "",
                "   ",
                "www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf",
                "https:/www.ishares.com/uk/individual/en/products/251882/x",
                "https://www.ishares.com/uk/individual/en/products/251882/a b",
                "javascript:alert(1)",
                "file:///etc/passwd",
                "ftp://www.ishares.com/uk/individual/en/products/251882/x"
            })
    void anythingElseIsRefused(String url) {
        assertThatThrownBy(() -> parse(url))
                .isInstanceOfSatisfying(
                        BadRequestException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.EXPOSURE_SOURCE_URL));
    }

    @Test
    void longLinksAndNullAreRefused() {
        String tooLong = ISHARES + "?q=" + "a".repeat(500);
        assertThatThrownBy(() -> parse(tooLong)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> parse(null)).isInstanceOf(BadRequestException.class);
        String longSlug = "https://www.ishares.com/uk/individual/en/products/251882/" + "a".repeat(201);
        assertThatThrownBy(() -> parse(longSlug)).isInstanceOf(BadRequestException.class);
    }
}
