package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import com.giuseppesica.maney.marketdata.model.Sector;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Vanguard UK's ETF pages, {@code https://www.vanguard.co.uk/{professional|personal}/product/etf/{equity|bond}/{portId}/{slug}}
 * (docs/exposure-sources.md).
 *
 * <ul>
 *   <li>Sectors: the Angular transfer state ({@code <script id="serverApp-state">}) holds the site's API answers keyed
 *       by request hash; the first {@code b.data.funds[*].sectorDiversification} found has {@code sectorCode} (ICB
 *       industry), {@code fundPercent} and {@code date}. Mapped by code, never by name; "Other" (32201) is skipped.
 *   <li>Countries: the server-rendered market allocation table (the one with a "Country" column header), "As at
 *       &lt;date&gt;" above it; each row is {@code <th scope="row">name</th>}, the region, then the fund's % cell. Only
 *       tags and {@code scope} are matched: the {@code _ngcontent-…} attributes change with every build. The table
 *       lists the top 15 countries; the rest is "other" in the reports.
 *   <li>ISIN: {@code <meta name="isin" content="…">}.
 * </ul>
 */
public class VanguardExposureSource implements ExposureSource {

    static final String HOST = "www.vanguard.co.uk";

    // Newer funds have a letter before the number (E161: FTSE Global All Cap).
    private static final Pattern PATH = Pattern.compile(
            "/(professional|personal)/product/etf/(equity|bond)/([A-Z]?[0-9]{1,10})/([a-z0-9-]{1,200})/?");
    private static final Pattern PRODUCT = Pattern.compile("(professional|personal)/(equity|bond)/([A-Z]?[0-9]{1,10})");
    private static final Pattern SLUG = Pattern.compile("[a-z0-9-]{1,200}");
    private static final Pattern ISIN_META = Pattern.compile(
            "<meta\\s+(?:name=\"isin\"\\s+content=\"([^\"]*)\"|content=\"([^\"]*)\"\\s+name=\"isin\")",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ISIN = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]");
    private static final Pattern STATE =
            Pattern.compile("<script\\b[^>]*\\bid=\"serverApp-state\"[^>]*>(.*?)</script>", Pattern.DOTALL);
    private static final Pattern COUNTRY_HEADER =
            Pattern.compile("<th\\b[^>]*\\bscope=\"col\"[^>]*>\\s*Country\\s*</th>", Pattern.CASE_INSENSITIVE);
    private static final String COMMENTS = "(?:\\s*<!---->)*\\s*";
    private static final Pattern COUNTRY_ROW = Pattern.compile("<th\\b[^>]*\\bscope=\"row\"[^>]*>([^<]*)</th>"
            + COMMENTS + "<td\\b[^>]*>[^<]*</td>" + COMMENTS + "<td\\b[^>]*>" + COMMENTS + "(-?[0-9][0-9.,]*)\\s*%");
    private static final Pattern AS_AT = Pattern.compile("As at\\s+([0-9]{1,2}\\s+[A-Za-z]{3,9}\\.?\\s+[0-9]{4})");
    /** How far above the country table its "As at" date may be. */
    private static final int AS_AT_DISTANCE = 4000;

    private static final List<DateTimeFormatter> DATES =
            List.of(date("d MMM uuuu", Locale.UK), date("d MMMM uuuu", Locale.UK), date("d MMM uuuu", Locale.US));
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @Override
    public ExposureIssuer issuer() {
        return ExposureIssuer.VANGUARD;
    }

    @Override
    public Optional<SourceRef> parse(URI url) {
        String path = ExposureSource.pathOn(url, HOST);
        if (path == null) {
            return Optional.empty();
        }
        Matcher m = PATH.matcher(path);
        if (!m.matches()) {
            return Optional.empty();
        }
        return Optional.of(
                new SourceRef(ExposureIssuer.VANGUARD, m.group(1) + "/" + m.group(2) + "/" + m.group(3), m.group(4)));
    }

    @Override
    public URI url(SourceRef ref) {
        return urlOf(ref).orElseThrow(() -> new ExposureFetchException("The stored Vanguard link is not valid"));
    }

    static Optional<URI> urlOf(SourceRef ref) {
        if (ref.issuer() != ExposureIssuer.VANGUARD || ref.product() == null || ref.slug() == null) {
            return Optional.empty();
        }
        Matcher product = PRODUCT.matcher(ref.product());
        if (!product.matches() || !SLUG.matcher(ref.slug()).matches()) {
            return Optional.empty();
        }
        return Optional.of(URI.create("https://" + HOST + "/" + product.group(1) + "/product/etf/" + product.group(2)
                + "/" + product.group(3) + "/" + ref.slug()));
    }

    @Override
    public FetchedExposure read(String page, SourceRef ref) {
        String isin = isin(page);
        FetchedExposure.Dimension countries = countries(page);
        FetchedExposure.Dimension sectors = sectors(page);
        if (countries.isEmpty() && sectors.isEmpty()) {
            throw new ExposureFetchException("The Vanguard page has no country or sector weights");
        }
        return new FetchedExposure(isin, countries, sectors);
    }

    private static String isin(String page) {
        Matcher m = ISIN_META.matcher(page);
        if (m.find()) {
            String isin = (m.group(1) != null ? m.group(1) : m.group(2)).trim().toUpperCase(Locale.ROOT);
            if (ISIN.matcher(isin).matches()) {
                return isin;
            }
        }
        throw new ExposureFetchException("No ISIN on the Vanguard page: is it a fund's product page?");
    }

    private static FetchedExposure.Dimension countries(String page) {
        Matcher header = COUNTRY_HEADER.matcher(page);
        if (!header.find()) {
            return FetchedExposure.Dimension.EMPTY;
        }
        int tableStart = Math.max(page.lastIndexOf("<table", header.start()), 0);
        int tableEnd = page.indexOf("</table>", header.end());
        String table = page.substring(header.end(), tableEnd < 0 ? page.length() : tableEnd);
        Map<String, BigDecimal> weights = new LinkedHashMap<>();
        Matcher row = COUNTRY_ROW.matcher(table);
        while (row.find()) {
            String name = HtmlUtils.htmlUnescape(row.group(1)).trim();
            if (ExposureLabels.isSkippedCountry(name)) {
                continue;
            }
            Optional<String> code = ExposureLabels.countryCode(name);
            if (code.isEmpty()) {
                return FetchedExposure.Dimension.failed("Unknown country on the Vanguard page: " + name);
            }
            BigDecimal weight;
            try {
                weight = new BigDecimal(row.group(2).replace(",", ""));
            } catch (NumberFormatException e) {
                return FetchedExposure.Dimension.failed("Unreadable weight for " + name + " on the Vanguard page");
            }
            weights.merge(code.get(), weight, BigDecimal::add);
        }
        if (weights.isEmpty()) {
            return FetchedExposure.Dimension.failed("The Vanguard country table cannot be read");
        }
        return new FetchedExposure.Dimension(asAt(page, tableStart), weights, null);
    }

    /** The last "As at" date in the few thousand characters above the table. */
    private static LocalDate asAt(String page, int tableStart) {
        Matcher m = AS_AT.matcher(page).region(Math.max(0, tableStart - AS_AT_DISTANCE), tableStart);
        String last = null;
        while (m.find()) {
            last = m.group(1);
        }
        return last == null ? null : parseDate(last.replace(".", "").replaceAll("\\s+", " "));
    }

    private static FetchedExposure.Dimension sectors(String page) {
        Matcher script = STATE.matcher(page);
        if (!script.find()) {
            return FetchedExposure.Dimension.EMPTY;
        }
        JsonNode state;
        try {
            state = JSON.readTree(script.group(1));
        } catch (JacksonException e) {
            return FetchedExposure.Dimension.failed("The Vanguard page data cannot be read");
        }
        for (JsonNode entry : state.values()) {
            for (JsonNode fund : entry.path("b").path("data").path("funds").values()) {
                JsonNode sectors = fund.path("sectorDiversification");
                if (sectors.isArray() && !sectors.isEmpty()) {
                    return sectors(sectors);
                }
            }
        }
        return FetchedExposure.Dimension.EMPTY;
    }

    private static FetchedExposure.Dimension sectors(JsonNode rows) {
        Map<String, BigDecimal> weights = new LinkedHashMap<>();
        LocalDate asOf = null;
        for (JsonNode row : rows.values()) {
            String code = row.path("sectorCode").asString("").trim();
            if (ExposureLabels.isSkippedIcbCode(code)) {
                continue;
            }
            Optional<Sector> sector = ExposureLabels.icbSector(code);
            if (sector.isEmpty()) {
                return FetchedExposure.Dimension.failed("Unknown sector on the Vanguard page: "
                        + row.path("sectorName").asString("?") + " (" + code + ")");
            }
            JsonNode weight = row.path("fundPercent");
            if (weight.isNumber()) {
                weights.merge(sector.get().name(), weight.decimalValue(), BigDecimal::add);
            }
            LocalDate date = isoDate(row.path("date").asString(""));
            if (date != null && (asOf == null || date.isBefore(asOf))) {
                asOf = date;
            }
        }
        return new FetchedExposure.Dimension(asOf, weights, null);
    }

    private static LocalDate isoDate(String text) {
        try {
            return text.isEmpty() ? null : LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** "31 Oct 2026", "30 Sept 2026" (British abbreviations), "1 June 2026". */
    static LocalDate parseDate(String text) {
        for (DateTimeFormatter format : DATES) {
            try {
                return LocalDate.parse(text, format);
            } catch (DateTimeParseException e) {
                // try the next format
            }
        }
        return null;
    }

    private static DateTimeFormatter date(String pattern, Locale locale) {
        return new DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern(pattern)
                .toFormatter(locale);
    }
}
