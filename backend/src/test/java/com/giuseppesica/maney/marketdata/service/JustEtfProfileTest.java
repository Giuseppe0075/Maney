package com.giuseppesica.maney.marketdata.service;

import static com.giuseppesica.maney.marketdata.service.YahooPriceProviderTest.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.ProductType;
import com.giuseppesica.maney.marketdata.service.JustEtfProfile.Choice;
import com.giuseppesica.maney.marketdata.service.JustEtfProfile.Listing;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The ISIN resolver's reading of justETF profiles (trimmed copies of real pages) and its choice of the listing. */
class JustEtfProfileTest {

    @Test
    void readsNameStructureAssetClassAndEveryListingOfAnEtf() {
        JustEtfProfile profile = JustEtfProfile.parse(fixture("justetf-profile-vall.html"));

        assertThat(profile.isin()).isEqualTo("IE000VAHT5T0");
        assertThat(profile.name()).isEqualTo("Vanguard FTSE Global All-Cap UCITS ETF USD Accumulating");
        assertThat(profile.productType()).isEqualTo(ProductType.ETF);
        assertThat(profile.assetClass()).isEqualTo(AssetClass.EQUITY);
        assertThat(profile.listings())
                .containsExactly(
                        new Listing("xmil", "Borsa Italiana", "EUR", "VALL"),
                        new Listing("mund", "gettex", "EUR", "VGLA"),
                        new Listing("xams", "Euronext Amsterdam", "EUR", "VALL"),
                        new Listing("xlon", "London Stock Exchange", "USD", "VALU"),
                        new Listing("xlon", "London Stock Exchange", "GBP", "VALL"),
                        new Listing("xswx", "SIX Swiss Exchange", "USD", "VALL"),
                        new Listing("xswx", "SIX Swiss Exchange", "CHF", "VALL"),
                        new Listing("xetr", "XETRA", "EUR", "VGLA"));
    }

    @Test
    void picksXetraInEurOverBorsaItalianaAndLondonEvenWhenListedLast() {
        JustEtfProfile profile = JustEtfProfile.parse(fixture("justetf-profile-vall.html"));

        assertThat(profile.choose()).contains(new Choice("VGLA.DE", "XETRA", "EUR"));
        // A symbol the price providers understand: Google Finance's VGLA:ETR.
        assertThat(GoogleFinancePriceProvider.ticker("VGLA.DE")).hasToString("VGLA:ETR");
    }

    @Test
    void readsAnEtcAsACommodityAndPicksItsXetraListing() {
        JustEtfProfile profile = JustEtfProfile.parse(fixture("justetf-profile-sgln.html"));

        assertThat(profile.isin()).isEqualTo("IE00B4ND3602");
        assertThat(profile.name()).isEqualTo("iShares Physical Gold ETC");
        assertThat(profile.productType()).isEqualTo(ProductType.ETC);
        assertThat(profile.assetClass()).isEqualTo(AssetClass.COMMODITY);
        assertThat(profile.choose()).contains(new Choice("PPFB.DE", "XETRA", "EUR"));
    }

    @Test
    void theEurVenuesComeInOrderXetraBorsaItalianaAmsterdamParis() {
        Listing london = new Listing("xlon", "London Stock Exchange", "GBP", "VALL");
        Listing paris = new Listing("xpar", "Euronext Paris", "EUR", "VALP");
        Listing amsterdam = new Listing("xams", "Euronext Amsterdam", "EUR", "VALA");
        Listing milan = new Listing("xmil", "Borsa Italiana", "EUR", "VALM");

        assertThat(choose(london, paris, amsterdam, milan)).contains(new Choice("VALM.MI", "Borsa Italiana", "EUR"));
        assertThat(choose(london, paris, amsterdam)).contains(new Choice("VALA.AS", "Euronext Amsterdam", "EUR"));
        assertThat(choose(london, paris)).contains(new Choice("VALP.PA", "Euronext Paris", "EUR"));
    }

    @Test
    void thenAnyEurListingGoogleKnowsThenTheFirstItKnowsThenNone() {
        Listing gettex = new Listing("mund", "gettex", "EUR", "VGLA");
        Listing vienna = new Listing("xwbo", "Wiener Börse", "EUR", "VALW");
        Listing swiss = new Listing("xswx", "SIX Swiss Exchange", "CHF", "VALL");
        Listing pence = new Listing("xlon", "London Stock Exchange", "GBX", "SGLN");
        Listing milanInUsd = new Listing("xmil", "Borsa Italiana", "USD", "VALU");

        assertThat(choose(gettex, swiss, vienna)).contains(new Choice("VALW.VI", "Wiener Börse", "EUR"));
        // Borsa Italiana in USD is no preferred EUR listing: the first listing Google knows wins.
        assertThat(choose(gettex, swiss, milanInUsd)).contains(new Choice("VALL.SW", "SIX Swiss Exchange", "CHF"));
        // Pence are priced in pounds.
        assertThat(choose(gettex, pence)).contains(new Choice("SGLN.L", "London Stock Exchange", "GBP"));
        // gettex alone: Google knows no listing, Deutsche Börse prices it by ISIN.
        assertThat(choose(gettex)).isEmpty();
        assertThat(choose()).isEmpty();
    }

    @Test
    void mapsTheInvestmentFocusToAnAssetClass() {
        assertThat(JustEtfProfile.assetClass("Equity, World")).isEqualTo(AssetClass.EQUITY);
        assertThat(JustEtfProfile.assetClass("Bonds, EUR, Government")).isEqualTo(AssetClass.BOND);
        assertThat(JustEtfProfile.assetClass("Precious Metals, Gold")).isEqualTo(AssetClass.COMMODITY);
        assertThat(JustEtfProfile.assetClass("Commodities, Industrial Metals, Copper"))
                .isEqualTo(AssetClass.COMMODITY);
        assertThat(JustEtfProfile.assetClass("Money Market, EUR")).isEqualTo(AssetClass.MONEY_MARKET);
        assertThat(JustEtfProfile.assetClass("Real Estate, World")).isEqualTo(AssetClass.EQUITY);
        assertThat(JustEtfProfile.assetClass("Cryptocurrencies, Bitcoin")).isEqualTo(AssetClass.OTHER);
        // A focus Maney does not know (justETF changed its wording) is unknown, not OTHER: nothing is overwritten.
        assertThat(JustEtfProfile.assetClass("Thematic baskets, World")).isNull();
        assertThat(JustEtfProfile.productType("Fund of funds")).isNull();
    }

    @Test
    void aPageWithoutListingsOrInvestmentFocusSaysNothingAboutThem() {
        String page = fixture("justetf-profile-no-listings.html")
                .replace("tl_etf-basics_value_investment-focus", "tl_etf-basics_value_focus-renamed");
        JustEtfProfile profile = JustEtfProfile.parse(page);

        assertThat(profile.listings()).isEmpty();
        assertThat(profile.assetClass()).isNull();
        // No listing rows at all: the listing is unknown, so the stored symbol, exchange and currency stay.
        assertThat(JustEtfIsinResolver.fromProfile(profile))
                .isEqualTo(new ResolvedInstrument(
                        "Vanguard FTSE Global All-Cap UCITS ETF USD Accumulating",
                        ProductType.ETF,
                        null,
                        null,
                        null,
                        null,
                        false));
        // With the focus still there, only the listing is unknown.
        assertThat(JustEtfProfile.parse(fixture("justetf-profile-no-listings.html"))
                        .assetClass())
                .isEqualTo(AssetClass.EQUITY);
    }

    @Test
    void aPageWithoutAnIsinIsNoProfile() {
        assertThatThrownBy(() -> JustEtfProfile.parse("<html><body>Search results</body></html>"))
                .isInstanceOf(ExposureFetchException.class);
    }

    @Test
    void anIsinJustEtfDoesNotKnowRedirectsToItsSearch() {
        JustEtfExposureSource source = new JustEtfExposureSource();

        assertThat(source.isNotFoundRedirect(
                        URI.create("https://www.justetf.com/en/search.html?query=US0378331005&search=ETFS")))
                .isTrue();
        assertThat(source.isNotFoundRedirect(URI.create("https://www.justetf.com/en/etf-profile.html?isin=X")))
                .isFalse();
        assertThat(source.isNotFoundRedirect(URI.create("https://evil.example/en/search.html")))
                .isFalse();
    }

    @Test
    void anIsinOnlyTheSearchKnowsPrefersAEurVenueAndFallsBackToTheIsinAsName() {
        ResolvedInstrument share = JustEtfIsinResolver.fromCandidates(
                "US0378331005",
                List.of(
                        new InstrumentCandidate("AAPL", "Apple Inc.", "NASDAQ", "EQUITY", null),
                        new InstrumentCandidate("APC.DE", "Apple Inc.", "XETRA", "EQUITY", null)));
        assertThat(share)
                .isEqualTo(new ResolvedInstrument(
                        "Apple Inc.", ProductType.STOCK, AssetClass.EQUITY, "APC.DE", "XETRA", "EUR", true));

        // Deutsche Börse's search: a venue and a currency, no name, type or symbol (priced by ISIN): all unknown.
        ResolvedInstrument unnamed = JustEtfIsinResolver.fromCandidates(
                "DE0007164600", List.of(new InstrumentCandidate(null, null, "Xetra", null, "EUR")));
        assertThat(unnamed).isEqualTo(new ResolvedInstrument(null, null, null, null, "Xetra", "EUR", false));

        // The pick has no name but another hit does.
        assertThat(JustEtfIsinResolver.fromCandidates(
                                "DE0007164600",
                                List.of(
                                        new InstrumentCandidate(null, null, "Xetra", null, "EUR"),
                                        new InstrumentCandidate("SAP", " SAP SE ", "NYSE", "ETF", "USD")))
                        .name())
                .isEqualTo("SAP SE");
    }

    @Test
    void aProfileWithoutAnyListingGoogleKnowsIsPricedByIsinInEur() {
        JustEtfProfile profile = new JustEtfProfile(
                "IE000VAHT5T0",
                "Fund",
                ProductType.ETF,
                AssetClass.EQUITY,
                List.of(new Listing("mund", "gettex", "EUR", "VGLA")));

        assertThat(JustEtfIsinResolver.fromProfile(profile))
                .isEqualTo(new ResolvedInstrument("Fund", ProductType.ETF, AssetClass.EQUITY, null, null, "EUR", true));
    }

    private static java.util.Optional<Choice> choose(Listing... listings) {
        return new JustEtfProfile("IE000VAHT5T0", "Fund", ProductType.ETF, AssetClass.EQUITY, List.of(listings))
                .choose();
    }
}
