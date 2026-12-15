package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import com.giuseppesica.maney.marketdata.model.Sector;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;

/**
 * justETF's ETF profile, by ISIN ({@code https://www.justetf.com/en/etf-profile.html?isin=IE00B5BMR087}): the main
 * source for issuers Maney cannot read, and the filler of the dimensions an issuer page does not publish
 * (docs/exposure-sources.md, "Gaps"). The page shows the top four countries and sectors plus "Other"; a "Show more"
 * link loads the whole list through a Wicket request bound to the page's session, which {@link #dataUrls} rebuilds
 * from constants plus the checked page version and ISIN. Sectors are justETF's own classification, mapped to the nearest
 * GICS sector, so they are approximate.
 */
public class JustEtfExposureSource implements ExposureSource {

    static final String HOST = "www.justetf.com";
    /** The stored slug: justETF pages have none, the product is the ISIN. */
    static final String SLUG = "etf-profile";

    private static final Pattern PATH = Pattern.compile("/[a-z]{2}(-[a-z]{2})?/etf-profile\\.html");
    private static final Pattern SEARCH_PATH = Pattern.compile("/[a-z]{2}(-[a-z]{2})?/search\\.html");
    private static final Pattern ISIN = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]");
    private static final Pattern ISIN_PARAM = Pattern.compile("(?:^|&)isin=([A-Za-z0-9]{12})(?:&|$)");
    private static final Pattern CANONICAL = Pattern.compile(
            "<link rel=\"canonical\" href=\"https://www\\.justetf\\.com/[a-z-]{2,5}/etf-profile\\.html\\?isin=([A-Z0-9]{12})\"");
    private static final Pattern REFERENCE_DATE =
            Pattern.compile("data-testid=\"tl_etf-holdings_reference-date\">\\s*As of\\s+([0-9]{2}/[0-9]{2}/[0-9]{4})");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT);
    private static final Pattern PERCENT = Pattern.compile("([0-9]{1,3}(?:\\.[0-9]{1,4})?)%");
    private static final String DATA_PATH = "/en/etf-profile.html";
    private static final Pattern DATA_QUERY = Pattern.compile("[0-9]{1,6}(?:-[0-9]{1,6}(?:\\.[0-9]{1,6}){0,3})?"
            + "-holdingsSection-(?:countries-loadMoreCountries|sectors-loadMoreSectors)&isin=[A-Z]{2}[A-Z0-9]{9}[0-9]"
            + "&_wicket=1");

    /** The two lists, in the order of {@link #dataUrls}. */
    private enum Table {
        COUNTRIES("countries", "loadMoreCountries"),
        SECTORS("sectors", "loadMoreSectors");

        final String testId;
        final Pattern row;
        final Pattern loadMore;

        Table(String testId, String component) {
            this.testId = testId;
            this.row = Pattern.compile(
                    "data-testid=\"tl_etf-holdings_" + testId + "_value_name\">([^<]*)</td>.*?"
                            + "data-testid=\"tl_etf-holdings_" + testId + "_value_percentage\">([^<]*)</span>",
                    Pattern.DOTALL);
            this.loadMore = Pattern.compile("\"u\":\"/[a-z-]{2,5}/etf-profile\\.html\\?([0-9]{1,6}(?:-[0-9]{1,6}"
                    + "(?:\\.[0-9]{1,6}){0,3})?)-holdingsSection-" + testId + "-" + component + "&isin=([A-Z0-9]{12})"
                    + "&_wicket=1\"");
        }
    }

    @Override
    public ExposureIssuer issuer() {
        return ExposureIssuer.JUSTETF;
    }

    @Override
    public Optional<SourceRef> parse(URI url) {
        String path = ExposureSource.pathOn(url, HOST);
        if (path == null || !PATH.matcher(path).matches() || url.getRawQuery() == null) {
            return Optional.empty();
        }
        Matcher isin = ISIN_PARAM.matcher(url.getRawQuery());
        if (!isin.find()) {
            return Optional.empty();
        }
        String code = isin.group(1).toUpperCase(Locale.ROOT);
        return ISIN.matcher(code).matches()
                ? Optional.of(new SourceRef(ExposureIssuer.JUSTETF, code, SLUG))
                : Optional.empty();
    }

    @Override
    public URI url(SourceRef ref) {
        return urlOf(ref).orElseThrow(() -> new ExposureFetchException("The stored justETF link is not valid"));
    }

    static Optional<URI> urlOf(SourceRef ref) {
        if (ref.issuer() != ExposureIssuer.JUSTETF
                || ref.product() == null
                || !ISIN.matcher(ref.product()).matches()
                || !SLUG.equals(ref.slug())) {
            return Optional.empty();
        }
        return Optional.of(profileUrl(ref.product()));
    }

    /** The English profile page of {@code isin}, which must be a valid ISIN. */
    static URI profileUrl(String isin) {
        return URI.create("https://" + HOST + "/en/etf-profile.html?isin=" + isin);
    }

    /** The reference of a fund's profile, to fill gaps. */
    static SourceRef refOf(String isin) {
        return new SourceRef(ExposureIssuer.JUSTETF, isin, SLUG);
    }

    @Override
    public boolean browserUserAgent() {
        return false;
    }

    @Override
    public boolean keepsSession() {
        return true;
    }

    /** justETF sends an ISIN it does not know to its search page. */
    @Override
    public boolean isNotFoundRedirect(URI target) {
        String path = ExposureSource.pathOn(target, HOST);
        return path != null && SEARCH_PATH.matcher(path).matches();
    }

    @Override
    public Map<String, String> dataHeaders(URI url) {
        if (JustEtfPriceHistory.isUrl(url)) {
            return Map.of("Accept", "application/json");
        }
        // What the page's own "Show more" sends; Wicket answers an ajax-response with the whole table.
        Matcher isin = ISIN_PARAM.matcher(url.getRawQuery() == null ? "" : url.getRawQuery());
        return Map.of(
                "Wicket-Ajax",
                "true",
                "Wicket-Ajax-BaseURL",
                "en/etf-profile.html?isin=" + (isin.find() ? isin.group(1) : ""),
                "X-Requested-With",
                "XMLHttpRequest");
    }

    @Override
    public List<URI> dataUrls(String page, SourceRef ref) {
        String isin = isin(page);
        List<URI> urls = new ArrayList<>();
        for (Table table : Table.values()) {
            loadMore(page, table, isin).ifPresent(urls::add);
        }
        return urls;
    }

    /**
     * The "Show more" requests, and the price-history requests of {@link JustEtfPriceHistory} (same site, same pace).
     */
    @Override
    public boolean isDataUrl(URI url) {
        if (JustEtfPriceHistory.isUrl(url)) {
            return true;
        }
        String path = ExposureSource.pathOn(url, HOST);
        return DATA_PATH.equals(path)
                && url.getRawFragment() == null
                && url.getRawQuery() != null
                && DATA_QUERY.matcher(url.getRawQuery()).matches();
    }

    @Override
    public FetchedExposure read(String page, SourceRef ref) {
        return read(page, List.of(), ref);
    }

    /** Each list from its "Show more" answer when the page has that link, from the page otherwise. */
    @Override
    public FetchedExposure read(String page, List<String> data, SourceRef ref) {
        String isin = isin(page);
        LocalDate asOf = asOf(page);
        int next = 0;
        Map<Table, FetchedExposure.Dimension> dimensions = new LinkedHashMap<>();
        for (Table table : Table.values()) {
            if (loadMore(page, table, isin).isPresent()) {
                if (next >= data.size()) {
                    throw new ExposureFetchException("The justETF data did not all arrive");
                }
                String answer = data.get(next++);
                dimensions.put(
                        table,
                        answer == null
                                ? FetchedExposure.Dimension.failed(
                                        "The justETF " + table.testId + " could not be loaded")
                                : dimension(table, answer, asOf));
            } else {
                dimensions.put(table, dimension(table, page, asOf));
            }
        }
        if (next != data.size()) {
            throw new ExposureFetchException("The justETF data did not all arrive");
        }
        FetchedExposure.Dimension countries = dimensions.get(Table.COUNTRIES);
        FetchedExposure.Dimension sectors = dimensions.get(Table.SECTORS);
        if (countries.isEmpty() && sectors.isEmpty()) {
            throw new ExposureNoDataException("The justETF page has no country or sector weights");
        }
        return new FetchedExposure(isin, countries, sectors);
    }

    /** The ISIN of a justETF profile page (its canonical link). */
    static String isin(String page) {
        Matcher m = CANONICAL.matcher(page);
        if (!m.find() || !ISIN.matcher(m.group(1)).matches()) {
            throw new ExposureFetchException("No ISIN on the justETF page: is it an ETF's profile?");
        }
        return m.group(1);
    }

    private static Optional<URI> loadMore(String page, Table table, String isin) {
        Matcher m = table.loadMore.matcher(page);
        while (m.find()) {
            if (m.group(2).equals(isin)) {
                return Optional.of(URI.create("https://" + HOST + DATA_PATH + "?" + m.group(1) + "-holdingsSection-"
                        + table.testId + "-" + (table == Table.COUNTRIES ? "loadMoreCountries" : "loadMoreSectors")
                        + "&isin=" + isin + "&_wicket=1"));
            }
        }
        return Optional.empty();
    }

    private static LocalDate asOf(String page) {
        Matcher m = REFERENCE_DATE.matcher(page);
        if (!m.find()) {
            return null;
        }
        try {
            return LocalDate.parse(m.group(1), DATE);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static FetchedExposure.Dimension dimension(Table table, String html, LocalDate asOf) {
        Map<String, BigDecimal> weights = new LinkedHashMap<>();
        Matcher row = table.row.matcher(html);
        while (row.find()) {
            String label = HtmlUtils.htmlUnescape(row.group(1)).trim();
            Matcher percent = PERCENT.matcher(row.group(2).trim());
            if (!percent.matches()) {
                return FetchedExposure.Dimension.failed("Unreadable weight on the justETF page: " + row.group(2));
            }
            Optional<String> key;
            if (table == Table.COUNTRIES) {
                if (ExposureLabels.isSkippedCountry(label)) {
                    continue;
                }
                key = ExposureLabels.countryCode(label);
            } else {
                if (ExposureLabels.isSkippedJustEtfSector(label)) {
                    continue;
                }
                key = ExposureLabels.justEtfSector(label).map(Sector::name);
            }
            if (key.isEmpty()) {
                return FetchedExposure.Dimension.failed("Unknown " + (table == Table.COUNTRIES ? "country" : "sector")
                        + " on the justETF page: " + label);
            }
            weights.merge(key.get(), new BigDecimal(percent.group(1)), BigDecimal::add);
        }
        return weights.isEmpty() ? FetchedExposure.Dimension.EMPTY : new FetchedExposure.Dimension(asOf, weights, null);
    }
}
