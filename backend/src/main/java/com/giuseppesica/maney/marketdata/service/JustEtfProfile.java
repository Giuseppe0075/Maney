package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.ProductType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;

/**
 * What the ISIN resolver reads from justETF's profile page ({@code /en/etf-profile.html?isin=…}, ETFs and ETCs alike):
 * the name, the legal structure (ETF, ETC, ETN), the investment focus (its first part is the asset class) and the
 * "Listings" table of the "Stock exchange" section, one row per venue and trade currency with the venue's MIC in the
 * row's {@code data-testid}. Parsing and the choice of the listing are pure, so they are tested on a saved page.
 */
public record JustEtfProfile(
        String isin, String name, ProductType productType, AssetClass assetClass, List<Listing> listings) {

    /** A row of the listings table: the venue's MIC (lower case), its name, the trade currency and the ticker. */
    public record Listing(String mic, String venue, String currency, String ticker) {}

    /** The listing prices are taken from, in the form the price providers understand ({@code VGLA.DE}). */
    public record Choice(String symbol, String exchange, String currency) {}

    /** MIC → Yahoo-style suffix, for the venues Google Finance knows (see {@link GoogleFinancePriceProvider#EXCHANGES}). */
    static final Map<String, String> SUFFIX_BY_MIC = Map.ofEntries(
            Map.entry("xetr", "DE"),
            Map.entry("xmil", "MI"),
            Map.entry("xams", "AS"),
            Map.entry("xpar", "PA"),
            Map.entry("xlon", "L"),
            Map.entry("xfra", "F"),
            Map.entry("xswx", "SW"),
            Map.entry("xbru", "BR"),
            Map.entry("xmad", "MC"),
            Map.entry("xwbo", "VI"),
            Map.entry("xlis", "LS"),
            Map.entry("xcse", "CO"),
            Map.entry("xsto", "ST"),
            Map.entry("xhel", "HE"),
            Map.entry("xosl", "OL"),
            Map.entry("xdub", "IR"));

    /** The EUR venues preferred, in order: Xetra, Borsa Italiana, Euronext Amsterdam, Euronext Paris. */
    static final List<String> PREFERRED_EUR_MICS = List.of("xetr", "xmil", "xams", "xpar");

    static final int MAX_NAME_LENGTH = 200;
    static final int MAX_EXCHANGE_LENGTH = 32;
    private static final String EUR = "EUR";

    private static final Pattern NAME = Pattern.compile("data-testid=\"etf-profile-header_etf-name\">([^<]+)<");
    private static final Pattern LEGAL_STRUCTURE =
            Pattern.compile("data-testid=\"tl_etf-basics_value_legal-structure\">([^<]*)<");
    private static final Pattern INVESTMENT_FOCUS =
            Pattern.compile("data-testid=\"tl_etf-basics_value_investment-focus\">([^<]*)<");
    private static final Pattern ROW =
            Pattern.compile("<tr data-testid=\"etf-trade-data-panel_row-([a-z0-9]{2,8})\">(.*?)</tr>", Pattern.DOTALL);
    private static final Pattern TICKER = Pattern.compile("[A-Z0-9][A-Z0-9.\\-]{0,19}");
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    /**
     * Reads a profile page.
     *
     * @throws ExposureFetchException if the page has no ISIN or no name (not a profile page)
     */
    static JustEtfProfile parse(String page) {
        String isin = JustEtfExposureSource.isin(page);
        String name = first(NAME, page)
                .map(JustEtfProfile::text)
                .filter(n -> !n.isEmpty())
                .orElseThrow(() -> new ExposureFetchException("No name on the justETF page"));
        if (name.length() > MAX_NAME_LENGTH) {
            name = name.substring(0, MAX_NAME_LENGTH);
        }
        ProductType productType = first(LEGAL_STRUCTURE, page)
                .map(JustEtfProfile::text)
                .map(JustEtfProfile::productType)
                .orElse(null);
        AssetClass assetClass = first(INVESTMENT_FOCUS, page)
                .map(JustEtfProfile::text)
                .map(JustEtfProfile::assetClass)
                .orElse(null);
        List<Listing> listings = new ArrayList<>();
        Matcher row = ROW.matcher(page);
        while (row.find()) {
            String mic = row.group(1);
            String cells = row.group(2);
            String venue = cell(cells, mic, "listing");
            String currency = cell(cells, mic, "trade-currency").toUpperCase(Locale.ROOT);
            String ticker = cell(cells, mic, "ticker").toUpperCase(Locale.ROOT);
            if (!venue.isEmpty() && !currency.isEmpty() && !ticker.isEmpty()) {
                listings.add(new Listing(mic, venue, currency, ticker));
            }
        }
        return new JustEtfProfile(isin, name, productType, assetClass, List.copyOf(listings));
    }

    /**
     * The listing to price from: Xetra, Borsa Italiana, Euronext Amsterdam or Euronext Paris in EUR (in this order),
     * else any other EUR listing Google Finance knows, else the first listing it knows; empty when it knows none (the
     * instrument is then priced by ISIN on Deutsche Börse, in EUR). Prices in pence ({@code GBX}) count as GBP, as the
     * providers convert them.
     */
    Optional<Choice> choose() {
        List<Listing> usable = listings.stream().filter(JustEtfProfile::usable).toList();
        for (String mic : PREFERRED_EUR_MICS) {
            Optional<Listing> preferred = usable.stream()
                    .filter(l -> l.mic().equals(mic) && EUR.equals(l.currency()))
                    .findFirst();
            if (preferred.isPresent()) {
                return preferred.map(JustEtfProfile::choice);
            }
        }
        return usable.stream()
                .filter(l -> EUR.equals(l.currency()))
                .findFirst()
                .or(() -> usable.stream().findFirst())
                .map(JustEtfProfile::choice);
    }

    private static boolean usable(Listing listing) {
        return SUFFIX_BY_MIC.containsKey(listing.mic())
                && TICKER.matcher(listing.ticker()).matches()
                && CURRENCY.matcher(listing.currency()).matches();
    }

    private static Choice choice(Listing listing) {
        String venue = listing.venue();
        return new Choice(
                listing.ticker() + "." + SUFFIX_BY_MIC.get(listing.mic()),
                venue.length() > MAX_EXCHANGE_LENGTH ? venue.substring(0, MAX_EXCHANGE_LENGTH) : venue,
                "GBX".equals(listing.currency()) ? "GBP" : listing.currency());
    }

    /** The product of a legal structure; null for one Maney does not know (the page may have changed). */
    static ProductType productType(String legalStructure) {
        return switch (legalStructure.trim().toUpperCase(Locale.ROOT)) {
            case "ETF" -> ProductType.ETF;
            case "ETC" -> ProductType.ETC;
            case "ETN" -> ProductType.ETN;
            default -> null;
        };
    }

    /**
     * The asset class of an investment focus such as {@code Equity, World} or {@code Precious Metals, Gold}; null for a
     * focus Maney does not know (the page may have changed), so a stored class is not overwritten with a guess.
     */
    static AssetClass assetClass(String investmentFocus) {
        String kind = investmentFocus.split(",", 2)[0].trim().toLowerCase(Locale.ROOT);
        return switch (kind) {
            // Real estate funds hold listed property companies: weighted like equity funds.
            case "equity", "real estate" -> AssetClass.EQUITY;
            case "bonds", "bond", "fixed income" -> AssetClass.BOND;
            case "commodities", "commodity", "precious metals" -> AssetClass.COMMODITY;
            case "money market" -> AssetClass.MONEY_MARKET;
            case "cryptocurrencies", "multi-asset", "alternative investments" -> AssetClass.OTHER;
            default -> null;
        };
    }

    private static String cell(String cells, String mic, String column) {
        Matcher m = Pattern.compile("data-testid=\"etf-trade-data-panel_row-" + mic + "_" + column + "\">([^<]*)<")
                .matcher(cells);
        return m.find() ? text(m.group(1)) : "";
    }

    private static Optional<String> first(Pattern pattern, String page) {
        Matcher m = pattern.matcher(page);
        return m.find() ? Optional.of(m.group(1)) : Optional.empty();
    }

    private static String text(String html) {
        return HtmlUtils.htmlUnescape(html).trim();
    }
}
