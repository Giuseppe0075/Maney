package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.marketdata.service.DeutscheBoersePriceProvider.BadTradeFileException;
import com.giuseppesica.maney.marketdata.service.DeutscheBoersePriceProvider.Venue;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.RestClient;

/**
 * Against a hand-trimmed copy of real Deutsche Börse post-trade data (a listing and one Xetra minute) and small
 * made-up minute files served by an in-memory fake of the site; no real network calls.
 */
class DeutscheBoersePriceProviderTest {

    private static final String IWDA = "IE00B4L5Y983";
    private static final String ENER = "DE000ENER6Y0";
    private static final String X = "LU0290358497";
    private static final String Y = "IE00BK5BQT80";

    static byte[] gzip(String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }

    static String trade(String isin, String price, String currency, String time, String mic, String flags) {
        return """
                {"messageId":"m","rts":1,"tradingDateAndTime":"%s","instrumentIdentificationCode":"%s","price":%s,\
                "priceCurrency":"%s","priceNotation":"MONE","quantity":1,"venueOfExecution":"%s"%s,"tradingSystem":"CLOB"}""".formatted(time, isin, price, currency, mic, flags == null ? "" : ",\"flags\":\"" + flags + "\"");
    }

    static String trade(String isin, String price, String time, String mic) {
        return trade(isin, price, "EUR", time, mic, "ALGO");
    }

    private static List<Quote> read(byte[] gzip) {
        return DeutscheBoersePriceProvider.readTrades(gzip, "XETR");
    }

    private static List<PriceTarget> eur(String... isins) {
        return Arrays.stream(isins).map(i -> new PriceTarget(i, "EUR")).toList();
    }

    @Test
    void theListingGivesThisVenuesMinuteFilesNewestFirst() {
        byte[] listing =
                YahooPriceProviderTest.fixture("deutsche-boerse-listing.json").getBytes(StandardCharsets.UTF_8);

        assertThat(DeutscheBoersePriceProvider.parseListing(listing, Venue.XETR))
                .containsExactly(
                        "DETR-posttrade-2026-12-10T15_34.json.gz",
                        "DETR-posttrade-2026-12-10T15_33.json.gz",
                        "DETR-posttrade-2026-12-10T15_32.json.gz",
                        "DETR-posttrade-2026-12-09T23_59.json.gz"); // not the daily file, nor foreign names
        assertThat(DeutscheBoersePriceProvider.parseListing(listing, Venue.XFRA))
                .containsExactly("DFRA-posttrade-2026-12-10T15_34.json.gz");
    }

    @Test
    void onlyTradingHoursFilesAreConsideredGroupedByDay() {
        List<String> newestFirst = List.of(
                "DETR-posttrade-2026-12-12T10_00.json.gz", // Saturday
                "DETR-posttrade-2026-12-10T21_30.json.gz", // 22:30 in Frankfurt: closed
                "DETR-posttrade-2026-12-10T21_00.json.gz", // 22:00: the last after-hours trades
                "DETR-posttrade-2026-12-10T07_00.json.gz", // 08:00
                "DETR-posttrade-2026-12-10T06_30.json.gz", // 07:30: Xetra closed
                "DETR-posttrade-2026-12-09T16_35.json.gz");

        assertThat(DeutscheBoersePriceProvider.tradingDayFiles(newestFirst, Venue.XETR))
                .containsExactly(
                        Map.entry(
                                LocalDate.of(2026, 12, 10),
                                List.of(
                                        "DETR-posttrade-2026-12-10T21_00.json.gz",
                                        "DETR-posttrade-2026-12-10T07_00.json.gz")),
                        Map.entry(LocalDate.of(2026, 12, 9), List.of("DETR-posttrade-2026-12-09T16_35.json.gz")));
        assertThat(Venue.XGAT.inSession("DGAT-posttrade-2026-12-10T06_30.json.gz"))
                .isTrue(); // Tradegate opens 07:30
        assertThat(Venue.XETR.inSession("DETR-posttrade-2026-07-01T06_00.json.gz"))
                .isTrue(); // 08:00 summer time
    }

    @Test
    void readsPricesPerUnitAndNamesTheVenueOfExecution() {
        List<Quote> trades = read(gzip(YahooPriceProviderTest.fixture("deutsche-boerse-trades.ndjson")));

        // The PERC bond and the broken lines are skipped.
        assertThat(trades).extracting(Quote::key).containsExactly(ENER, ENER, IWDA, IWDA, "IE00BDT6FR16");
        Quote iwda = trades.get(3);
        assertThat(iwda.price()).isEqualByComparingTo("127.31");
        assertThat(iwda.currency()).isEqualTo("EUR");
        assertThat(iwda.quotedAt()).isEqualTo(Instant.parse("2026-12-10T15:34:51.120Z"));
        assertThat(iwda.source()).isEqualTo("XETR"); // executed on XETA
        assertThat(trades.get(4).currency()).isEqualTo("USD");

        assertThat(DeutscheBoersePriceProvider.source("XETS", "XFRA")).isEqualTo("XETR");
        assertThat(DeutscheBoersePriceProvider.source("FRAB", "XETR")).isEqualTo("XFRA");
        assertThat(DeutscheBoersePriceProvider.source("XGRM", "XETR")).isEqualTo("XGAT");
        assertThat(DeutscheBoersePriceProvider.source("XMUN", "XETR")).isEqualTo("XMUN");
        assertThat(DeutscheBoersePriceProvider.source(null, "XGAT")).isEqualTo("XGAT");
    }

    @Test
    void correctionsAndTradesThatFormNoPriceAreIgnored() {
        String t = "2026-12-10T15:34:00Z";
        List<Quote> trades = read(gzip(String.join(
                "\n",
                trade(X, "1", "EUR", t, "XETA", "CANC"),
                trade(X, "2", "EUR", t, "XETA", "AMND"),
                trade(X, "3", "EUR", t, "XGAT", "ALGO,NPFT"),
                trade(X, "4", "EUR", t, "FRAA", "BENC"),
                trade(X, "5", "EUR", t, "XETA", "ALGO,RFPT"),
                trade(X, "6", "EUR", t, "XETA", null),
                trade(X, "7", "EUR", t, "XETA", "ALGO"))));

        assertThat(trades).extracting(q -> q.price().intValue()).containsExactly(5, 6, 7);
    }

    @Test
    void emptyFilesHaveNoTradesAndBrokenOnesAreRefused() {
        byte[] good = gzip(trade(X, "10", "2026-12-10T10:00:00Z", "XETA") + "\n");

        assertThat(read(new byte[0])).isEmpty();
        assertThat(read(gzip(""))).isEmpty(); // what an empty minute really is: a 20-byte gzip
        assertThat(read(good)).hasSize(1);
        assertThatThrownBy(() -> read(Arrays.copyOf(good, good.length - 8)))
                .isInstanceOf(BadTradeFileException.class)
                .hasMessageContaining("truncated");
        assertThatThrownBy(() -> read("plain text".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(BadTradeFileException.class);
    }

    @Test
    void hugeFilesAndLinesAreRefused() {
        assertThatThrownBy(() -> read(gzip("a".repeat(DeutscheBoersePriceProvider.MAX_LINE_CHARS + 1))))
                .isInstanceOf(BadTradeFileException.class)
                .hasMessageContaining("line");
        String line = trade(X, "10", "2026-12-10T10:00:00Z", "XETA") + "\n";
        String bomb = line.repeat((int) (DeutscheBoersePriceProvider.MAX_UNZIPPED_BYTES / line.length()) + 1);
        assertThatThrownBy(() -> read(gzip(bomb)))
                .isInstanceOf(BadTradeFileException.class)
                .hasMessageContaining("unzipped");
    }

    @Test
    void afterAGapTheLatestTradeAndEachDaysLastTradeAreFound() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(Venue.XETR, "2026-12-09T10_00", trade(X, "100", "2026-12-09T10:00:30Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-09T10_00", "2026-12-09T10_01");
        DeutscheBoersePriceProvider provider = site.provider();

        assertThat(provider.latest(eur(X)).get(X).price()).isEqualByComparingTo("100");

        // Nobody opened the app until the next morning: the rest of that day and the new day are published.
        site.file(Venue.XETR, "2026-12-09T16_35", trade(X, "105", "2026-12-09T16:35:12Z", "XETA")); // closing auction
        site.file(Venue.XETR, "2026-12-09T18_02", trade(X, "106", "2026-12-09T18:02:05Z", "XETA")); // after hours
        site.file(Venue.XETR, "2026-12-10T08_00", trade(X, "107", "2026-12-10T08:00:20Z", "XETA"));
        site.file(Venue.XETR, "2026-12-10T09_00", trade(X, "108", "2026-12-10T09:00:10Z", "XETB"));
        site.listing(
                Venue.XETR,
                "2026-12-09T10_00",
                "2026-12-09T10_01",
                "2026-12-09T10_02",
                "2026-12-09T16_35",
                "2026-12-09T18_02",
                "2026-12-09T21_30", // 22:30 in Frankfurt: never downloaded
                "2026-12-10T08_00",
                "2026-12-10T08_01",
                "2026-12-10T09_00");
        site.downloads.clear();

        Quote quote = provider.latest(eur(X)).get(X);

        assertThat(quote.price()).isEqualByComparingTo("108");
        assertThat(quote.quotedAt()).isEqualTo(Instant.parse("2026-12-10T09:00:10Z"));
        assertThat(quote.source()).isEqualTo("XETR");
        assertThat(quote.previousClose()).isNull();
        assertThat(quote.earlierCloses())
                .containsExactly(new DailyClose(LocalDate.of(2026, 12, 9), new BigDecimal("106"), "EUR"));
        // Backwards from the newest file of each day, stopping at the first trade: nothing else is downloaded.
        assertThat(site.downloads).containsExactly("DETR-2026-12-10T09_00", "DETR-2026-12-09T18_02");

        site.file(Venue.XETR, "2026-12-10T09_01", trade(X, "109", "2026-12-10T09:01:00Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-10T08_00", "2026-12-10T08_01", "2026-12-10T09_00", "2026-12-10T09_01");
        site.downloads.clear();

        Quote next = provider.latest(eur(X)).get(X);

        assertThat(next.price()).isEqualByComparingTo("109");
        assertThat(next.earlierCloses()).isEmpty();
        assertThat(site.downloads).containsExactly("DETR-2026-12-10T09_01");
    }

    @Test
    void anIsinWithoutNewTradesKeepsItsLastTradeAndANewIsinIsLookedUpInFilesAlreadyRead() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(Venue.XETR, "2026-12-10T10_00", trade(Y, "20", "2026-12-10T10:00:01Z", "XETA"));
        site.file(Venue.XETR, "2026-12-10T10_01", trade(X, "10", "2026-12-10T10:01:01Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-10T10_00", "2026-12-10T10_01");
        DeutscheBoersePriceProvider provider = site.provider();
        assertThat(provider.latest(eur(X))).containsOnlyKeys(X);

        site.listing(Venue.XETR, "2026-12-10T10_00", "2026-12-10T10_01", "2026-12-10T10_02");
        site.downloads.clear();
        Map<String, Quote> quotes = provider.latest(eur(X, Y));

        assertThat(quotes.get(X).price()).isEqualByComparingTo("10"); // from memory
        assertThat(quotes.get(Y).price()).isEqualByComparingTo("20"); // Y is new: older files are read for it
        assertThat(site.downloads)
                .containsExactly("DETR-2026-12-10T10_02", "DETR-2026-12-10T10_01", "DETR-2026-12-10T10_00");
    }

    @Test
    void theMostRecentTradeWinsWhateverTheVenueAndXetraBreaksTies() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(
                Venue.XETR,
                "2026-12-10T15_00",
                trade(X, "50", "2026-12-10T15:00:40Z", "XETA"),
                trade(Y, "20", "2026-12-10T15:00:10Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-10T15_00");
        site.file(Venue.XFRA, "2026-12-10T15_00", trade(X, "50.5", "2026-12-10T15:00:50Z", "FRAA"));
        site.listing(Venue.XFRA, "2026-12-10T15_00");
        site.file(Venue.XGAT, "2026-12-10T20_30", trade(Y, "21", "2026-12-10T20:30:05Z", "XGAT"));
        site.listing(Venue.XGAT, "2026-12-10T15_00", "2026-12-10T20_30");

        Map<String, Quote> quotes = site.provider().latest(eur(X, Y));

        assertThat(quotes.get(X).source()).isEqualTo("XETR"); // same minute as Frankfurt's
        assertThat(quotes.get(X).price()).isEqualByComparingTo("50");
        assertThat(quotes.get(Y).source()).isEqualTo("XGAT"); // a stale Xetra trade does not hide it
        assertThat(quotes.get(Y).price()).isEqualByComparingTo("21");
    }

    @Test
    void tradesInTheInstrumentsCurrencyAreUsedWhenThereAreAny() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(
                Venue.XETR,
                "2026-12-10T10_00",
                trade(X, "55", "EUR", "2026-12-10T10:00:01Z", "XETA", null),
                trade(X, "60", "USD", "2026-12-10T10:00:05Z", "XETA", null),
                trade(Y, "30", "USD", "2026-12-10T10:00:07Z", "XETA", null));
        site.file(Venue.XETR, "2026-12-10T10_05", trade(X, "61", "USD", "2026-12-10T10:05:00Z", "XETA", null));
        site.listing(Venue.XETR, "2026-12-10T10_00", "2026-12-10T10_05");

        Map<String, Quote> quotes = site.provider().latest(eur(X, Y));
        assertThat(quotes.get(X).currency()).isEqualTo("EUR");
        assertThat(quotes.get(X).price()).isEqualByComparingTo("55");
        assertThat(quotes.get(Y).currency()).isEqualTo("USD"); // no EUR trade at all: the USD one

        Quote usd = new FakeDeutscheBoerse(site)
                .provider()
                .latest(List.of(new PriceTarget(X, "USD")))
                .get(X);
        assertThat(usd.price()).isEqualByComparingTo("61");
    }

    @Test
    void aBadFileIsSkippedAndNotReadAgain() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(Venue.XETR, "2026-12-10T10_00", trade(X, "10", "2026-12-10T10:00:00Z", "XETA"));
        site.bodies.put(
                site.path(Venue.XETR, "2026-12-10T10_01"), "<html>oops</html>".getBytes(StandardCharsets.UTF_8));
        byte[] truncated = gzip(trade(X, "11", "2026-12-10T10:02:00Z", "XETA"));
        site.bodies.put(site.path(Venue.XETR, "2026-12-10T10_02"), Arrays.copyOf(truncated, truncated.length - 8));
        site.listing(Venue.XETR, "2026-12-10T10_00", "2026-12-10T10_01", "2026-12-10T10_02");
        DeutscheBoersePriceProvider provider = site.provider();

        assertThat(provider.latest(eur(X)).get(X).price()).isEqualByComparingTo("10");
        site.downloads.clear();
        assertThat(provider.latest(eur(X)).get(X).price()).isEqualByComparingTo("10");
        assertThat(site.downloads).isEmpty();
    }

    @Test
    void aNetworkErrorStopsTheVenueWhichIsReadAgainNextTime() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(Venue.XETR, "2026-12-10T10_00", trade(X, "10", "2026-12-10T10:00:00Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-10T10_00", "2026-12-10T10_01");
        site.fail(site.path(Venue.XETR, "2026-12-10T10_01"), HttpStatus.INTERNAL_SERVER_ERROR, 2); // with its retry
        site.file(Venue.XFRA, "2026-12-10T09_00", trade(X, "9.9", "2026-12-10T09:00:00Z", "FRAA"));
        site.listing(Venue.XFRA, "2026-12-10T09_00");
        DeutscheBoersePriceProvider provider = site.provider();

        assertThat(provider.latest(eur(X)).get(X).source()).isEqualTo("XFRA");

        site.downloads.clear();
        Quote quote = provider.latest(eur(X)).get(X);
        assertThat(quote.source()).isEqualTo("XETR");
        assertThat(site.downloads).containsExactly("DETR-2026-12-10T10_01", "DETR-2026-12-10T10_00");
    }

    @Test
    void aShortRateLimitIsRetriedOnce() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(Venue.XETR, "2026-12-10T10_00", trade(X, "10", "2026-12-10T10:00:00Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-10T10_00");
        site.fail("/api/DETR-posttrade", HttpStatus.TOO_MANY_REQUESTS, 1); // Retry-After: 0

        assertThat(site.provider().latest(eur(X))).containsKey(X);
    }

    @Test
    void aRateLimitStopsTheVenueWhichIsLeftAloneForAWhile() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(Venue.XETR, "2026-12-10T10_00", trade(X, "10", "2026-12-10T10:00:00Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-10T10_00");
        site.file(Venue.XFRA, "2026-12-10T09_00", trade(X, "9.9", "2026-12-10T09:00:00Z", "FRAA"));
        site.listing(Venue.XFRA, "2026-12-10T09_00");
        site.fail("/api/DETR-posttrade", HttpStatus.TOO_MANY_REQUESTS, 10);
        DeutscheBoersePriceProvider provider = site.provider();

        assertThat(provider.latest(eur(X)).get(X).source()).isEqualTo("XFRA");
        assertThat(site.requests).filteredOn("/api/DETR-posttrade"::equals).hasSize(2); // one retry, no loop

        site.requests.clear();
        assertThat(provider.latest(eur(X)).get(X).source()).isEqualTo("XFRA");
        assertThat(provider.search("IE00BDT6FR16")).isEmpty();
        assertThat(site.requests).noneMatch(r -> r.contains("DETR")); // backing off
    }

    @Test
    void aRateLimitedDownloadAskingForALongPauseIsNotRetried() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(Venue.XETR, "2026-12-10T10_00", trade(X, "10", "2026-12-10T10:00:00Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-10T10_00", "2026-12-10T10_01");
        site.retryAfter = "120";
        site.fail(site.path(Venue.XETR, "2026-12-10T10_01"), HttpStatus.TOO_MANY_REQUESTS, 10);
        site.file(Venue.XGAT, "2026-12-10T09_00", trade(X, "9.9", "2026-12-10T09:00:00Z", "XGAT"));
        site.listing(Venue.XGAT, "2026-12-10T09_00");

        assertThat(site.provider().latest(eur(X)).get(X).source()).isEqualTo("XGAT");
        assertThat(site.downloads).containsExactly("DETR-2026-12-10T10_01", "DGAT-2026-12-10T09_00");
    }

    @Test
    void eachRefreshDownloadsAtMostItsBudgetNewestFirstAndTheNextContinues() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(Venue.XETR, "2026-12-10T09_00", trade(X, "108", "2026-12-10T09:00:10Z", "XETA"));
        site.daily(
                Venue.XETR,
                "2026-12-09",
                trade(X, "105", "2026-12-09T16:35:12Z", "XETA"),
                trade(Y, "20", "2026-12-09T16:35:12Z", "XETA"),
                trade(X, "106", "2026-12-09T18:02:05Z", "XETA"));
        site.listing(
                Venue.XETR,
                "2026-12-09T15_00",
                "2026-12-10T09_00",
                "2026-12-10T09_01",
                "2026-12-10T09_02",
                "2026-12-10T09_03",
                "2026-12-10T09_04",
                "2026-12-10T09_05",
                "2026-12-10T09_06");
        DeutscheBoersePriceProvider provider = site.provider(3);

        // X has no known trade: the past day's daily file first gives it a price (that day's close) at once, then
        // today's minutes newest first.
        Quote first = provider.latest(eur(X)).get(X);
        assertThat(first.price()).isEqualByComparingTo("106");
        assertThat(first.quotedAt()).isEqualTo(Instant.parse("2026-12-09T18:02:05Z"));
        assertThat(site.downloads)
                .containsExactly("DETR-daily-2026-12-09", "DETR-2026-12-10T09_06", "DETR-2026-12-10T09_05");
        assertThat(provider.catchingUp()).isTrue(); // the next refresh is due soon, market open or not

        site.downloads.clear();
        assertThat(provider.latest(eur(X)).get(X).price()).isEqualByComparingTo("106");
        assertThat(site.downloads)
                .containsExactly("DETR-2026-12-10T09_04", "DETR-2026-12-10T09_03", "DETR-2026-12-10T09_02");

        // Today's latest price, with the past day's close from its daily file, not its minute files.
        site.downloads.clear();
        Quote quote = provider.latest(eur(X)).get(X);
        assertThat(quote.price()).isEqualByComparingTo("108");
        assertThat(quote.earlierCloses())
                .containsExactly(new DailyClose(LocalDate.of(2026, 12, 9), new BigDecimal("106"), "EUR"));
        assertThat(site.downloads).containsExactly("DETR-2026-12-10T09_01", "DETR-2026-12-10T09_00");
        assertThat(provider.catchingUp()).isFalse();

        site.downloads.clear();
        Quote again = provider.latest(eur(X)).get(X);
        assertThat(again.price()).isEqualByComparingTo("108");
        assertThat(again.earlierCloses()).isEmpty();
        assertThat(site.downloads).isEmpty();
    }

    @Test
    void aNewIsinGetsTheLastCloseFirstWhileKnownOnesKeepNewestFirst() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(Venue.XETR, "2026-12-10T09_02", trade(X, "108", "2026-12-10T09:02:10Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-09T15_00", "2026-12-10T09_00", "2026-12-10T09_01", "2026-12-10T09_02");
        DeutscheBoersePriceProvider provider = site.provider(2);
        assertThat(provider.latest(eur(X)).get(X).price()).isEqualByComparingTo("108");

        // Y is added: it trades rarely, its last trade is in the past day's daily file.
        site.daily(Venue.XETR, "2026-12-09", trade(Y, "20", "2026-12-09T16:35:12Z", "XETA"));
        site.file(Venue.XETR, "2026-12-10T09_03", trade(X, "109", "2026-12-10T09:03:10Z", "XETA"));
        site.listing(
                Venue.XETR,
                "2026-12-09T15_00",
                "2026-12-10T09_00",
                "2026-12-10T09_01",
                "2026-12-10T09_02",
                "2026-12-10T09_03");
        site.downloads.clear();

        Map<String, Quote> quotes = provider.latest(eur(X, Y));

        // Newest first would read 09_03 first: the older daily file comes first because Y has no price yet.
        assertThat(site.downloads).containsExactly("DETR-daily-2026-12-09", "DETR-2026-12-10T09_03");
        assertThat(quotes.get(Y).price()).isEqualByComparingTo("20");
        assertThat(quotes.get(X).price()).isEqualByComparingTo("109");
    }

    @Test
    void anUnreadableDailyFileIsReplacedByTheMinuteFiles() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.daily(Venue.XETR, "2026-12-09");
        site.bodies.put(site.dailyPath(Venue.XETR, "2026-12-09"), "not a gzip".getBytes(StandardCharsets.UTF_8));
        site.file(Venue.XETR, "2026-12-09T18_02", trade(X, "106", "2026-12-09T18:02:05Z", "XETA"));
        site.file(Venue.XETR, "2026-12-10T09_00", trade(X, "108", "2026-12-10T09:00:10Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-09T18_01", "2026-12-09T18_02", "2026-12-09T18_03", "2026-12-10T09_00");

        Quote quote = site.provider().latest(eur(X)).get(X);

        assertThat(quote.earlierCloses())
                .containsExactly(new DailyClose(LocalDate.of(2026, 12, 9), new BigDecimal("106"), "EUR"));
        // X has no known trade, so the daily file is tried first.
        assertThat(site.downloads)
                .containsExactly(
                        "DETR-daily-2026-12-09",
                        "DETR-2026-12-10T09_00",
                        "DETR-2026-12-09T18_03",
                        "DETR-2026-12-09T18_02");
    }

    @Test
    void whileAnotherRefreshReadsFilesTheAnswerComesFromMemory() throws Exception {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.file(Venue.XETR, "2026-12-10T10_00", trade(X, "10", "2026-12-10T10:00:00Z", "XETA"));
        site.listing(Venue.XETR, "2026-12-10T10_00");
        DeutscheBoersePriceProvider provider = site.provider();
        provider.latest(eur(X));

        CountDownLatch release = new CountDownLatch(1);
        site.blockOn = "/api/DETR-posttrade";
        site.release = release;
        CompletableFuture<Map<String, Quote>> slow = CompletableFuture.supplyAsync(() -> provider.latest(eur(X)));
        while (!site.blocked) {
            Thread.sleep(10);
        }
        long start = System.nanoTime();
        Map<String, Quote> fromMemory = provider.latest(eur(X));
        release.countDown();

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(fromMemory.get(X).price()).isEqualByComparingTo("10");
        assertThat(slow.get(10, TimeUnit.SECONDS)).containsKey(X);
    }

    @Test
    void searchFindsAnIsinInTheNewestFilesOrInMemory() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        site.listing(Venue.XETR, "2026-12-10T15_33", "2026-12-10T15_34");
        site.bodies.put(
                site.path(Venue.XETR, "2026-12-10T15_34"),
                gzip(YahooPriceProviderTest.fixture("deutsche-boerse-trades.ndjson")));
        DeutscheBoersePriceProvider provider = site.provider();

        assertThat(provider.search(" ie00b4l5y983 "))
                .containsExactly(new InstrumentCandidate(null, null, "Xetra", null, "EUR"));
        assertThat(provider.search("IE00BDT6FR16"))
                .containsExactly(new InstrumentCandidate(null, null, "Xetra", null, "USD"));
        assertThat(provider.search(Y)).isEmpty(); // in no recent file
        site.requests.clear();
        assertThat(provider.search("iShares Core MSCI World")).isEmpty(); // no search API
        assertThat(site.requests).isEmpty();

        provider.latest(eur(IWDA));
        site.requests.clear();
        assertThat(provider.search(IWDA)).hasSize(1);
        assertThat(site.requests).isEmpty(); // known: answered from memory
    }

    @Test
    void searchFailsOnlyWhenNoVenueAnswers() {
        FakeDeutscheBoerse site = new FakeDeutscheBoerse();
        for (Venue venue : Venue.values()) {
            site.fail("/api/" + venue.prefix, HttpStatus.SERVICE_UNAVAILABLE, 1);
        }

        assertThatThrownBy(() -> site.provider().search(IWDA)).isInstanceOf(MarketDataUnavailableException.class);
    }

    @Test
    void thereIsNoHistory() {
        DeutscheBoersePriceProvider provider = new FakeDeutscheBoerse().provider();

        assertThat(provider.providesHistory()).isFalse();
        assertThat(provider.history(IWDA, LocalDate.of(2024, 1, 1))).isEmpty();
        assertThat(provider.key()).isEqualTo(PriceKey.ISIN);
    }

    /**
     * The site in memory: listings and minute files by path. Unknown paths answer 404; a venue without a listing has
     * no files. Records the files downloaded as {@code DETR-2026-12-10T09_00}.
     */
    static final class FakeDeutscheBoerse implements ClientHttpRequestFactory {

        final Map<String, byte[]> bodies = new ConcurrentHashMap<>();
        final Map<String, Deque<HttpStatus>> failures = new ConcurrentHashMap<>();
        final Map<Venue, List<String>> dailies = new ConcurrentHashMap<>();
        volatile String retryAfter = "0";
        final List<String> requests = new CopyOnWriteArrayList<>();
        final List<String> downloads = new CopyOnWriteArrayList<>();
        volatile String blockOn;
        volatile CountDownLatch release;
        volatile boolean blocked;

        FakeDeutscheBoerse() {
            for (Venue venue : Venue.values()) {
                bodies.put("/api/" + venue.prefix, "{\"CurrentFiles\":[]}".getBytes(StandardCharsets.UTF_8));
            }
        }

        /** Another site with the same files. */
        FakeDeutscheBoerse(FakeDeutscheBoerse other) {
            bodies.putAll(other.bodies);
        }

        DeutscheBoersePriceProvider provider() {
            return provider(1000);
        }

        DeutscheBoersePriceProvider provider(int maxDownloads) {
            return new DeutscheBoersePriceProvider(
                    DeutscheBoersePriceProvider.configure(RestClient.builder())
                            .requestFactory(this)
                            .build(),
                    maxDownloads,
                    Duration.ZERO);
        }

        String dailyPath(Venue venue, String day) {
            return "/api/download/" + venue.prefix + "-daily-" + day + ".json.gz";
        }

        /** A daily file, listed by the next {@link #listing} call. */
        void daily(Venue venue, String day, String... lines) {
            bodies.put(dailyPath(venue, day), gzip(String.join("\n", lines) + "\n"));
            dailies.computeIfAbsent(venue, v -> new CopyOnWriteArrayList<>()).add(day);
        }

        String path(Venue venue, String minute) {
            return "/api/download/" + venue.prefix + "-" + minute + ".json.gz";
        }

        void file(Venue venue, String minute, String... lines) {
            bodies.put(path(venue, minute), gzip(String.join("\n", lines) + "\n"));
        }

        /** The venue's listing (given oldest first); minutes without a file get an empty one. */
        void listing(Venue venue, String... minutes) {
            StringBuilder json = new StringBuilder("{\"CurrentFiles\":[");
            for (String day : dailies.getOrDefault(venue, List.of())) {
                json.append('"')
                        .append(venue.prefix)
                        .append("-daily-")
                        .append(day)
                        .append(".json.gz\",");
            }
            for (int i = minutes.length - 1; i >= 0; i--) {
                json.append('"')
                        .append(venue.prefix)
                        .append('-')
                        .append(minutes[i])
                        .append(".json.gz\"");
                json.append(i > 0 ? "," : "");
                bodies.putIfAbsent(path(venue, minutes[i]), gzip(""));
            }
            bodies.put("/api/" + venue.prefix, json.append("]}").toString().getBytes(StandardCharsets.UTF_8));
        }

        void fail(String path, HttpStatus status, int times) {
            Deque<HttpStatus> queue = failures.computeIfAbsent(path, p -> new ArrayDeque<>());
            for (int i = 0; i < times; i++) {
                queue.add(status);
            }
        }

        @Override
        public ClientHttpRequest createRequest(URI uri, HttpMethod method) {
            String path = uri.getRawPath();
            requests.add(path);
            if (path.startsWith("/api/download/")) {
                downloads.add(path.substring("/api/download/".length())
                        .replace("-posttrade", "")
                        .replace(".json.gz", ""));
            }
            if (path.equals(blockOn)) {
                blockOn = null;
                blocked = true;
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            MockClientHttpRequest request = new MockClientHttpRequest(method, uri);
            Deque<HttpStatus> queue = failures.get(path);
            HttpStatus failure = queue == null ? null : queue.poll();
            byte[] body = bodies.get(path);
            MockClientHttpResponse response;
            if (failure != null) {
                response = new MockClientHttpResponse(new byte[0], failure);
                response.getHeaders().add("Retry-After", retryAfter);
            } else if (body != null) {
                response = new MockClientHttpResponse(body, HttpStatus.OK);
            } else {
                response = new MockClientHttpResponse(new byte[0], HttpStatus.NOT_FOUND);
            }
            request.setResponse(response);
            return request;
        }
    }
}
