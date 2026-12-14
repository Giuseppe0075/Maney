package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import com.giuseppesica.maney.marketdata.model.Sector;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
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
 * Invesco's English ETF pages ({@code https://www.invesco.com/uk/en/financial-products/etfs/<fund>.html}). The page
 * carries its content as JSON in {@code data-model-json}: the fund's ISIN and locale, and the fund-level country and
 * sector charts, whose weights the browser then loads from {@code dng-api.invesco.com}. Maney does the same two steps:
 * {@link #dataUrls} builds those API requests from constant parts plus the checked ISIN, locale and chart settings, and
 * {@link #read(String, List, SourceRef)} maps their answers. Invesco lists the top countries plus "Other", which stays
 * unclassified; labels are camel case ({@code UnitedStates}, {@code informationTechnology}).
 */
public class InvescoExposureSource implements ExposureSource {

    static final String HOST = "www.invesco.com";
    static final String DATA_HOST = "dng-api.invesco.com";

    private static final Pattern PATH =
            Pattern.compile("/([a-z]{2})/en/financial-products/etfs/([a-z0-9-]{1,200})\\.html/?");
    private static final Pattern COUNTRY_SITE = Pattern.compile("[a-z]{2}");
    private static final Pattern SLUG = Pattern.compile("[a-z0-9-]{1,200}");
    private static final Pattern MODEL = Pattern.compile("\\bdata-model-json=\"([^\"]*)\"");
    private static final Pattern ISIN = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]");
    private static final Pattern LOCALE = Pattern.compile("[a-z]{2}_[A-Z]{2}");
    private static final Pattern PARAM_VALUE = Pattern.compile("[A-Za-z]{1,40}");
    private static final String DATA_PREFIX = "/cache/v1/accounts/";
    private static final Pattern DATA_PATH = Pattern.compile(
            "/cache/v1/accounts/[a-z]{2}_[A-Z]{2}/shareclasses/[A-Z]{2}[A-Z0-9]{9}[0-9]/weightedHoldings/fund");
    private static final Pattern DATA_QUERY = Pattern.compile(
            "idType=isin&breakdown=(country|sector)(&(productCode|replicationMethod|assetType)=[A-Za-z]{1,40}){0,3}");

    /** The breakdowns read, in the order of {@link #dataUrls}. */
    private static final List<String> BREAKDOWNS = List.of("country", "sector");

    /** The chart settings passed on to the API, as the page's own request does. */
    private static final List<String> PASSED_PARAMS = List.of("productCode", "replicationMethod", "assetType");

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @Override
    public ExposureIssuer issuer() {
        return ExposureIssuer.INVESCO;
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
        return Optional.of(new SourceRef(ExposureIssuer.INVESCO, m.group(1), m.group(2)));
    }

    @Override
    public URI url(SourceRef ref) {
        return urlOf(ref).orElseThrow(() -> new ExposureFetchException("The stored Invesco link is not valid"));
    }

    static Optional<URI> urlOf(SourceRef ref) {
        if (ref.issuer() != ExposureIssuer.INVESCO
                || ref.product() == null
                || ref.slug() == null
                || !COUNTRY_SITE.matcher(ref.product()).matches()
                || !SLUG.matcher(ref.slug()).matches()) {
            return Optional.empty();
        }
        return Optional.of(URI.create(
                "https://" + HOST + "/" + ref.product() + "/en/financial-products/etfs/" + ref.slug() + ".html"));
    }

    @Override
    public boolean browserUserAgent() {
        return false;
    }

    @Override
    public List<URI> dataUrls(String page, SourceRef ref) {
        Plan plan = plan(page);
        return plan.charts().stream().map(chart -> dataUrl(plan, chart)).toList();
    }

    @Override
    public boolean isDataUrl(URI url) {
        String path = ExposureSource.pathOn(url, DATA_HOST);
        return path != null
                && url.getRawFragment() == null
                && DATA_PATH.matcher(path).matches()
                && url.getRawQuery() != null
                && DATA_QUERY.matcher(url.getRawQuery()).matches();
    }

    /** Never used: Invesco's weights come only with the data requests. */
    @Override
    public FetchedExposure read(String page, SourceRef ref) {
        throw new ExposureFetchException("Invesco pages are read with their data");
    }

    @Override
    public FetchedExposure read(String page, List<String> data, SourceRef ref) {
        Plan plan = plan(page);
        if (data.size() != plan.charts().size()) {
            throw new ExposureFetchException("The Invesco data did not all arrive");
        }
        FetchedExposure.Dimension countries = FetchedExposure.Dimension.EMPTY;
        FetchedExposure.Dimension sectors = FetchedExposure.Dimension.EMPTY;
        for (int i = 0; i < data.size(); i++) {
            String breakdown = plan.charts().get(i).breakdown();
            FetchedExposure.Dimension dimension = dimension(breakdown, data.get(i), plan.isin());
            if (breakdown.equals("country")) {
                countries = dimension;
            } else {
                sectors = dimension;
            }
        }
        if (countries.isEmpty() && sectors.isEmpty()) {
            throw new ExposureFetchException("The Invesco page has no country or sector weights");
        }
        return new FetchedExposure(plan.isin(), countries, sectors);
    }

    private static URI dataUrl(Plan plan, Chart chart) {
        StringBuilder url = new StringBuilder("https://")
                .append(DATA_HOST)
                .append(DATA_PREFIX)
                .append(plan.locale())
                .append("/shareclasses/")
                .append(plan.isin())
                .append("/weightedHoldings/fund?idType=isin&breakdown=")
                .append(chart.breakdown());
        chart.params()
                .forEach((name, value) ->
                        url.append('&').append(name).append('=').append(value));
        return URI.create(url.toString());
    }

    /** The ISIN, the locale and the fund-level charts the page shows, from its JSON model. */
    private static Plan plan(String page) {
        Matcher m = MODEL.matcher(page);
        if (!m.find()) {
            throw new ExposureFetchException("The Invesco page has no fund data: is it a fund's product page?");
        }
        JsonNode model;
        try {
            model = JSON.readTree(HtmlUtils.htmlUnescape(m.group(1)));
        } catch (JacksonException e) {
            throw new ExposureFetchException("The Invesco page could not be read");
        }
        JsonNode metadata = model.path("pageProps").path("productMetadata");
        String isin = metadata.path("isin").asString("").trim();
        if (!ISIN.matcher(isin).matches()) {
            throw new ExposureFetchException("No ISIN on the Invesco page: is it a fund's product page?");
        }
        String locale = metadata.path("locale").asString("").trim();
        if (!LOCALE.matcher(locale).matches()) {
            throw new ExposureFetchException("The Invesco page has no valid locale");
        }
        Map<String, Chart> charts = new LinkedHashMap<>();
        Deque<JsonNode> pending = new ArrayDeque<>();
        pending.push(model);
        while (!pending.isEmpty()) {
            JsonNode node = pending.pop();
            if (node.isObject()) {
                chart(node).ifPresent(chart -> charts.putIfAbsent(chart.breakdown(), chart));
            }
            if (node.isContainer()) {
                node.values().forEach(pending::push);
            }
        }
        List<Chart> ordered = new ArrayList<>();
        for (String breakdown : BREAKDOWNS) {
            if (charts.containsKey(breakdown)) {
                ordered.add(charts.get(breakdown));
            }
        }
        return new Plan(isin, locale, ordered);
    }

    /** A shown fund-level weights chart for a country or sector breakdown, with the settings its request passes. */
    private static Optional<Chart> chart(JsonNode node) {
        String breakdown = node.path("breakdown").asString("");
        if (!"weightedHoldings".equals(node.path("pieChartVariation").asString(""))
                || !"fund".equals(node.path("pieChartSubVariation").asString(""))
                || !BREAKDOWNS.contains(breakdown)
                || node.path("displayComponent").asBoolean(true) == false) {
            return Optional.empty();
        }
        Map<String, String> params = new LinkedHashMap<>();
        String template = node.path("pieChartApiUrl").asString("");
        int query = template.indexOf('?');
        if (query >= 0) {
            for (String pair : template.substring(query + 1).split("&")) {
                int equals = pair.indexOf('=');
                if (equals < 0) {
                    continue;
                }
                String name = pair.substring(0, equals);
                String value = pair.substring(equals + 1);
                if (PASSED_PARAMS.contains(name) && PARAM_VALUE.matcher(value).matches() && !params.containsKey(name)) {
                    params.put(name, value);
                }
            }
        }
        Map<String, String> ordered = new LinkedHashMap<>();
        for (String name : PASSED_PARAMS) {
            if (params.containsKey(name)) {
                ordered.put(name, params.get(name));
            }
        }
        return Optional.of(new Chart(breakdown, ordered));
    }

    private static FetchedExposure.Dimension dimension(String breakdown, String data, String isin) {
        if (data == null) {
            return FetchedExposure.Dimension.failed("The Invesco " + breakdown + " weights could not be loaded");
        }
        JsonNode answer;
        try {
            answer = JSON.readTree(data);
        } catch (JacksonException e) {
            return FetchedExposure.Dimension.failed("The Invesco " + breakdown + " weights could not be read");
        }
        String answerIsin = answer.path("isin").asString("").trim();
        if (!answerIsin.isEmpty() && !answerIsin.equals(isin)) {
            return FetchedExposure.Dimension.failed("Invesco sent the " + breakdown + " weights of another fund");
        }
        Map<String, BigDecimal> weights = new LinkedHashMap<>();
        for (JsonNode row : answer.path("holdingWeights").values()) {
            String name = row.path("name").asString("").trim();
            String label = words(name);
            Optional<String> key;
            if (breakdown.equals("country")) {
                if (ExposureLabels.isSkippedCountry(label)) {
                    continue;
                }
                key = ExposureLabels.countryCode(label);
            } else {
                if (ExposureLabels.isSkippedSector(label)) {
                    continue;
                }
                key = ExposureLabels.gicsSector(label).map(Sector::name);
            }
            if (key.isEmpty()) {
                return FetchedExposure.Dimension.failed("Unknown " + breakdown + " on the Invesco page: " + name);
            }
            JsonNode weight = row.path("value");
            if (weight.isNumber()) {
                weights.merge(key.get(), weight.decimalValue(), BigDecimal::add);
            }
        }
        return new FetchedExposure.Dimension(
                isoDate(answer.path("effectiveDate").asString("")), weights, null);
    }

    /** "UnitedStates" to "United States", "informationTechnology" to "information Technology". */
    static String words(String camelCase) {
        return camelCase.replaceAll("(?<=[a-z])(?=[A-Z])", " ");
    }

    private static LocalDate isoDate(String text) {
        try {
            return text.isEmpty() ? null : LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private record Plan(String isin, String locale, List<Chart> charts) {}

    private record Chart(String breakdown, Map<String, String> params) {}
}
