package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import com.giuseppesica.maney.marketdata.model.Sector;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * iShares' English product pages, {@code https://www.ishares.com/{site}/{audience}/en/products/{id}/{slug}}
 * (docs/exposure-sources.md). Localized pages translate the sector names, so they are not accepted. The slug is
 * required: without it the site answers 403.
 *
 * <p>The weights are the JSON in the entity-escaped {@code componentprops} attribute of the {@code exposureBreakdowns}
 * component: countries under {@code containersByNameMap.geography.subContainersByNameMap.countries}, sectors under
 * {@code containersByNameMap.sector}, each with parallel {@code dataPointsByNameMap.{code,type,fund}.value} arrays and
 * an {@code asOf} int ({@code yyyyMMdd}). Weights are {@code fund}, never {@code net}. Countries map by ISO code
 * ({@code CASHD_C} and {@code OTHR} skipped), sectors by GICS name. The ISIN is the page's {@code ISIN: …} text.
 */
public class IsharesExposureSource implements ExposureSource {

    static final String HOST = "www.ishares.com";

    /** The audience, e.g. {@code individual} or {@code investitori-privati}: words joined by hyphens, 40 chars at most. */
    private static final String AUDIENCE = "((?=[a-z-]{2,40}/)[a-z]+(?:-[a-z]+)*)";

    private static final Pattern PATH =
            Pattern.compile("/([a-z]{2})/" + AUDIENCE + "/en/products/([0-9]{1,12})/([a-z0-9-]{1,200})/?");
    private static final Pattern PRODUCT = Pattern.compile("([a-z]{2})/" + AUDIENCE + "/([0-9]{1,12})");
    private static final Pattern SLUG = Pattern.compile("[a-z0-9-]{1,200}");
    private static final Pattern ISIN = Pattern.compile("ISIN:\\s*([A-Z]{2}[A-Z0-9]{9}[0-9])(?![A-Za-z0-9])");
    private static final String COMPONENT = "data-componentname=\"exposureBreakdowns\"";
    private static final Pattern PROPS = Pattern.compile("componentprops=\"([^\"]*)\"");
    private static final Set<String> SKIPPED_CODES = Set.of("CASHD_C", "OTHR");
    private static final DateTimeFormatter AS_OF = DateTimeFormatter.BASIC_ISO_DATE;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @Override
    public ExposureIssuer issuer() {
        return ExposureIssuer.ISHARES;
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
                new SourceRef(ExposureIssuer.ISHARES, m.group(1) + "/" + m.group(2) + "/" + m.group(3), m.group(4)));
    }

    @Override
    public URI url(SourceRef ref) {
        return urlOf(ref).orElseThrow(() -> new ExposureFetchException("The stored iShares link is not valid"));
    }

    static Optional<URI> urlOf(SourceRef ref) {
        if (ref.issuer() != ExposureIssuer.ISHARES || ref.product() == null || ref.slug() == null) {
            return Optional.empty();
        }
        Matcher product = PRODUCT.matcher(ref.product());
        if (!product.matches() || !SLUG.matcher(ref.slug()).matches()) {
            return Optional.empty();
        }
        return Optional.of(URI.create("https://" + HOST + "/" + product.group(1) + "/" + product.group(2)
                + "/en/products/" + product.group(3) + "/" + ref.slug()));
    }

    @Override
    public FetchedExposure read(String page, SourceRef ref) {
        String isin = isin(page);
        JsonNode containers = exposureProps(page).path("containersByNameMap");
        FetchedExposure.Dimension countries = dimension(
                containers
                        .path("geography")
                        .path("subContainersByNameMap")
                        .path("countries")
                        .path("dataPointsByNameMap"),
                "country",
                IsharesExposureSource::countryKey);
        FetchedExposure.Dimension sectors = dimension(
                containers.path("sector").path("dataPointsByNameMap"), "sector", IsharesExposureSource::sectorKey);
        if (countries.isEmpty() && sectors.isEmpty()) {
            throw new ExposureFetchException("The iShares page has no country or sector weights");
        }
        return new FetchedExposure(isin, countries, sectors);
    }

    /** The one ISIN the page names in its {@code ISIN: …} text. */
    static String isin(String page) {
        Set<String> found = new TreeSet<>();
        Matcher m = ISIN.matcher(page);
        while (m.find()) {
            found.add(m.group(1));
        }
        if (found.isEmpty()) {
            throw new ExposureFetchException("No ISIN on the iShares page: is it a fund's product page?");
        }
        if (found.size() > 1) {
            throw new ExposureFetchException("The iShares page names several ISINs: " + String.join(", ", found));
        }
        return found.iterator().next();
    }

    /** The {@code exposureBreakdowns} component's properties, from the first {@code componentprops} after it. */
    private static JsonNode exposureProps(String page) {
        int component = page.indexOf(COMPONENT);
        if (component >= 0) {
            Matcher m = PROPS.matcher(page);
            if (m.find(component)) {
                try {
                    JsonNode props = JSON.readTree(HtmlUtils.htmlUnescape(m.group(1)));
                    if ("exposureBreakdowns".equals(props.path("componentId").asString(""))) {
                        return props;
                    }
                } catch (JacksonException e) {
                    throw new ExposureFetchException("The iShares exposure data cannot be read");
                }
            }
        }
        throw new ExposureFetchException("No exposure data on the iShares page");
    }

    /**
     * One dimension from its parallel arrays. The key function maps a row to a Maney key, empty to skip it, or throws
     * {@link UnmappedLabel}; a dimension the page lacks is empty.
     */
    private static FetchedExposure.Dimension dimension(
            JsonNode points, String name, Function<Row, Optional<String>> key) {
        JsonNode labels = points.path("type").path("value");
        JsonNode weights = points.path("fund").path("value");
        JsonNode codes = points.path("code").path("value");
        if (!labels.isArray() || !weights.isArray() || labels.isEmpty()) {
            return FetchedExposure.Dimension.EMPTY;
        }
        if (labels.size() != weights.size() || (codes.isArray() && codes.size() != labels.size())) {
            return FetchedExposure.Dimension.failed("The iShares " + name + " data is inconsistent");
        }
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (int i = 0; i < labels.size(); i++) {
            JsonNode weight = weights.get(i);
            Row row = new Row(labels.get(i).asString(""), codes.path(i).asString(""));
            Optional<String> mapped;
            try {
                mapped = key.apply(row);
            } catch (UnmappedLabel e) {
                return FetchedExposure.Dimension.failed(e.getMessage());
            }
            if (mapped.isPresent() && weight.isNumber()) {
                result.merge(mapped.get(), weight.decimalValue(), BigDecimal::add);
            }
        }
        return new FetchedExposure.Dimension(asOf(points.path("asOf").path("value")), result, null);
    }

    private static Optional<String> countryKey(Row row) {
        String code = row.code().trim().toUpperCase(Locale.ROOT);
        if (SKIPPED_CODES.contains(code) || ExposureLabels.isSkippedCountry(row.label())) {
            return Optional.empty();
        }
        if (!CountryInfo.isCountry(code)) {
            throw new UnmappedLabel("Unknown country on the iShares page: " + row.label() + " (" + row.code() + ")");
        }
        return Optional.of(code);
    }

    private static Optional<String> sectorKey(Row row) {
        if (ExposureLabels.isSkippedSector(row.label())) {
            return Optional.empty();
        }
        return Optional.of(ExposureLabels.gicsSector(row.label())
                .map(Sector::name)
                .orElseThrow(() -> new UnmappedLabel("Unknown sector on the iShares page: " + row.label())));
    }

    private static LocalDate asOf(JsonNode value) {
        String text = value.isNumber() ? value.asString() : value.asString("");
        try {
            return text.isEmpty() ? null : LocalDate.parse(text, AS_OF);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private record Row(String label, String code) {}

    private static final class UnmappedLabel extends RuntimeException {
        UnmappedLabel(String message) {
            super(message, null, false, false);
        }
    }
}
