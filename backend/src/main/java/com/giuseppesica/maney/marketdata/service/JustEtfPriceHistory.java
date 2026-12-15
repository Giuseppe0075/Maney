package com.giuseppesica.maney.marketdata.service;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * justETF's daily price history, by ISIN, in EUR (docs/phase-3-investments.md, "Price history"): the chart data of the
 * ETF profile, {@code /api/etfs/{isin}/performance-chart}, which needs no key. The series has one point per calendar
 * day up to yesterday (weekends and holidays repeat the previous value): weekends are dropped, and so is anything from
 * today on in the market zone (today's close follows the live quote). Requests go through the {@link
 * ExposurePageFetcher} as data requests of the justETF {@link ExposureSource}, so they share its timeouts, size cap and
 * spacing with the justETF exposure reads.
 */
public class JustEtfPriceHistory {

    static final String CURRENCY = "EUR";
    private static final Pattern ISIN = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]");
    private static final Pattern PATH = Pattern.compile("/api/etfs/[A-Z]{2}[A-Z0-9]{9}[0-9]/performance-chart");
    private static final String QUERY_PREFIX = "locale=en&currency=" + CURRENCY
            + "&valuesType=MARKET_VALUE&reduceData=false&includeDividends=false&dateFrom=";
    private static final Pattern QUERY = Pattern.compile(Pattern.quote(QUERY_PREFIX) + "[0-9]{4}-[0-9]{2}-[0-9]{2}");
    // numeric(19, 6): closes must stay below 10^13.
    private static final BigDecimal MAX_CLOSE = new BigDecimal("1E13");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private final ExposurePageFetcher fetcher;
    private final JustEtfExposureSource site;
    private final ZoneId marketZone;
    private final Clock clock;

    public JustEtfPriceHistory(
            ExposurePageFetcher fetcher, JustEtfExposureSource site, ZoneId marketZone, Clock clock) {
        this.fetcher = fetcher;
        this.site = site;
        this.marketZone = marketZone;
        this.clock = clock;
    }

    /**
     * Weekday closes of {@code isin} from {@code from} (inclusive) to yesterday, oldest first; empty when justETF does
     * not cover the fund (404) or has no points.
     *
     * @throws MarketDataUnavailableException if justETF cannot be reached, fails, or answers something unreadable
     */
    public List<DailyClose> history(String isin, LocalDate from) {
        if (isin == null || !ISIN.matcher(isin).matches()) {
            throw new MarketDataUnavailableException("Not an ISIN justETF can be asked for");
        }
        String json;
        try {
            json = fetcher.fetchData(site, url(isin, from));
        } catch (ExposureNoDataException e) {
            return List.of();
        } catch (ExposureFetchException e) {
            throw new MarketDataUnavailableException("justETF price history of " + isin + ": " + e.getMessage());
        }
        return parse(json, from, LocalDate.now(clock.withZone(marketZone)));
    }

    /** The chart request of {@code isin} (a valid ISIN) from {@code from}, built from constants. */
    static URI url(String isin, LocalDate from) {
        return URI.create("https://" + JustEtfExposureSource.HOST + "/api/etfs/" + isin + "/performance-chart?"
                + QUERY_PREFIX + from);
    }

    /** Whether {@code url} is exactly a request {@link #url} builds. */
    static boolean isUrl(URI url) {
        String path = ExposureSource.pathOn(url, JustEtfExposureSource.HOST);
        return path != null
                && PATH.matcher(path).matches()
                && url.getRawFragment() == null
                && url.getRawQuery() != null
                && QUERY.matcher(url.getRawQuery()).matches();
    }

    /**
     * The weekday points of a chart answer from {@code from} and before {@code today}, oldest first (a repeated date
     * keeps its last value). Pure, so it is tested on invented answers.
     *
     * @throws MarketDataUnavailableException if the answer is not the expected JSON or a point is unreadable
     */
    static List<DailyClose> parse(String json, LocalDate from, LocalDate today) {
        JsonNode series;
        try {
            series = JSON.readTree(json).path("series");
        } catch (JacksonException e) {
            throw new MarketDataUnavailableException("justETF answered something that is not JSON");
        }
        if (series.isMissingNode() || series.isNull()) {
            return List.of();
        }
        if (!series.isArray()) {
            throw new MarketDataUnavailableException("Unexpected justETF price history");
        }
        NavigableMap<LocalDate, BigDecimal> closes = new TreeMap<>();
        for (JsonNode point : series) {
            LocalDate date = date(point.path("date"));
            BigDecimal close = close(point.path("value").path("raw"));
            if (!date.isBefore(from) && date.isBefore(today) && isWeekday(date)) {
                closes.put(date, close);
            }
        }
        return closes.entrySet().stream()
                .map(e -> new DailyClose(e.getKey(), e.getValue(), CURRENCY))
                .toList();
    }

    private static LocalDate date(JsonNode node) {
        if (!node.isString()) {
            throw new MarketDataUnavailableException("A justETF price has no date");
        }
        try {
            return LocalDate.parse(node.asString());
        } catch (DateTimeParseException e) {
            throw new MarketDataUnavailableException("Unreadable date in the justETF price history");
        }
    }

    private static BigDecimal close(JsonNode node) {
        if (!node.isNumber()) {
            throw new MarketDataUnavailableException("A justETF price has no value");
        }
        BigDecimal close = node.decimalValue();
        if (close.signum() <= 0 || close.compareTo(MAX_CLOSE) >= 0) {
            throw new MarketDataUnavailableException("Unusable price in the justETF price history: " + close);
        }
        return close;
    }

    private static boolean isWeekday(LocalDate date) {
        return date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY;
    }
}
