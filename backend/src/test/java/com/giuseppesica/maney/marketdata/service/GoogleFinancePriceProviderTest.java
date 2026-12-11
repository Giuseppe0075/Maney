package com.giuseppesica.maney.marketdata.service;

import static com.giuseppesica.maney.marketdata.service.YahooPriceProviderTest.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.giuseppesica.maney.marketdata.service.GoogleFinancePriceProvider.Ticker;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * The ticker mapping, the page parser against trimmed copies of real Google Finance pages, and the HTTP behaviour
 * against a mock server; no real network calls.
 */
class GoogleFinancePriceProviderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);
    private static final Ticker VALL = new Ticker("VALL", "LON");
    private static final String QUOTE_URL = GoogleFinancePriceProvider.BASE_URL + "/quote/";

    private final RestClient.Builder builder = GoogleFinancePriceProvider.configure(RestClient.builder());
    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();

    private GoogleFinancePriceProvider provider(Duration spacing) {
        return new GoogleFinancePriceProvider(builder.build(), spacing, CLOCK);
    }

    private static PriceTarget target(String isin, String symbol) {
        return new PriceTarget(isin, "EUR", symbol);
    }

    // --- Ticker mapping ---

    @Test
    void yahooSuffixesMapToGoogleExchanges() {
        assertThat(GoogleFinancePriceProvider.ticker("IWDA.AS")).isEqualTo(new Ticker("IWDA", "AMS"));
        assertThat(GoogleFinancePriceProvider.ticker("vall.l")).isEqualTo(new Ticker("VALL", "LON"));
        assertThat(GoogleFinancePriceProvider.ticker(" EUNL.DE ")).isEqualTo(new Ticker("EUNL", "ETR"));
        assertThat(GoogleFinancePriceProvider.ticker("BT.A.L")).isEqualTo(new Ticker("BT.A", "LON"));
        assertThat(GoogleFinancePriceProvider.ticker("IWDA.AS")).hasToString("IWDA:AMS");
        Map<String, String> expected = Map.ofEntries(
                Map.entry("AS", "AMS"),
                Map.entry("L", "LON"),
                Map.entry("DE", "ETR"),
                Map.entry("F", "FRA"),
                Map.entry("MI", "BIT"),
                Map.entry("PA", "EPA"),
                Map.entry("SW", "SWX"),
                Map.entry("BR", "EBR"),
                Map.entry("MC", "BME"),
                Map.entry("VI", "VIE"),
                Map.entry("LS", "ELI"),
                Map.entry("CO", "CPH"),
                Map.entry("ST", "STO"),
                Map.entry("HE", "HEL"),
                Map.entry("OL", "OSL"),
                Map.entry("IR", "ISE"));
        expected.forEach((suffix, exchange) ->
                assertThat(GoogleFinancePriceProvider.ticker("X." + suffix)).isEqualTo(new Ticker("X", exchange)));
    }

    @Test
    void googleFormIsUsedAsIs() {
        assertThat(GoogleFinancePriceProvider.ticker("IWDA:AMS")).isEqualTo(new Ticker("IWDA", "AMS"));
        assertThat(GoogleFinancePriceProvider.ticker("swda:lon")).isEqualTo(new Ticker("SWDA", "LON"));
    }

    @Test
    void symbolsWithoutAKnownListingHaveNoTicker() {
        for (String symbol : new String[] {
            null, "", "  ", "IWDA", "IWDA.XX", "IWDA.", ".AS", "^GSPC", "EURUSD=X", "IWDA:", ":AMS", "A B.AS", "A:B:C"
        }) {
            assertThat(GoogleFinancePriceProvider.ticker(symbol)).as(symbol).isNull();
        }
    }

    // --- Page parser ---

    @Test
    void quoteComesFromTheDs2Block() {
        Quote quote = GoogleFinancePriceProvider.parseQuote(fixture("google-finance-vall-lon.html"), VALL)
                .orElseThrow();

        assertThat(quote.key()).isEqualTo("VALL:LON");
        assertThat(quote.price()).isEqualByComparingTo("3.566");
        assertThat(quote.currency()).isEqualTo("GBP");
        assertThat(quote.previousClose()).isEqualByComparingTo("3.567");
        assertThat(quote.quotedAt()).isEqualTo(Instant.ofEpochSecond(1797010200));
        assertThat(quote.source()).isEqualTo("GOOGLE:LON");
    }

    @Test
    void pencePricesAreConvertedToPounds() {
        Quote quote = GoogleFinancePriceProvider.parseQuote(
                        fixture("google-finance-swda-lon-pence.html"), new Ticker("SWDA", "LON"))
                .orElseThrow();

        assertThat(quote.currency()).isEqualTo("GBP");
        assertThat(quote.price()).isEqualByComparingTo("98.765");
        assertThat(quote.previousClose()).isEqualByComparingTo("98.62");
    }

    @Test
    void anUnknownListingHasNoQuote() {
        assertThat(GoogleFinancePriceProvider.parseQuote(
                        fixture("google-finance-not-found.html"), new Ticker("CSPX", "AMS")))
                .isEmpty();
        // The other kind of "not found" page: data blocks, but none with key ds:2.
        String withoutDs2 = fixture("google-finance-vall-lon.html").replace("key: 'ds:2'", "key: 'ds:99'");
        assertThat(GoogleFinancePriceProvider.parseQuote(withoutDs2, VALL)).isEmpty();
    }

    @Test
    void unexpectedPagesAreErrorsNotQuotes() {
        String page = fixture("google-finance-vall-lon.html");
        String ds2 = "<script>AF_initDataCallback({key: 'ds:2', hash: '1', data:%s, sideChannel: {}});</script>";
        List<String> garbage = List.of(
                "<html><body>Our systems have detected unusual traffic</body></html>",
                "",
                ds2.formatted("[[[[\"/g/x\",[\"VALL\",\"LON\"],\"Name\",5,\"GBP\",[3.5"), // truncated JSON
                ds2.formatted("{\"quote\": 3.5}"),
                ds2.formatted("[[[\"not an array\"]]]"),
                "<script>AF_initDataCallback({key: 'ds:2', hash: '1'});</script>", // no data
                page.replace("[\"VALL\",\"LON\"],\"Vanguard", "[\"VWRL\",\"LON\"],\"Vanguard"), // another listing
                page.replace("\"GBP\",[3.566", "\"ZAc\",[3.566"), // a minor unit that is not pence
                page.replace("\"GBP\",[3.566", "null,[3.566"),
                page.replace("[3.566,", "[\"3.566\","),
                page.replace("[3.566,", "[0,"),
                page.replace("[1797010200]", "[]"));

        for (String body : garbage) {
            assertThatThrownBy(() -> GoogleFinancePriceProvider.parseQuote(body, VALL))
                    .as(body.length() > 80 ? body.substring(0, 80) : body)
                    .isInstanceOf(MarketDataUnavailableException.class);
        }
    }

    @Test
    void aMissingPreviousCloseIsNull() {
        String page =
                fixture("google-finance-vall-lon.html").replace("null,3.567,\"#c2611f\"", "null,null,\"#c2611f\"");

        Quote quote = GoogleFinancePriceProvider.parseQuote(page, VALL).orElseThrow();

        assertThat(quote.price()).isEqualByComparingTo("3.566");
        assertThat(quote.previousClose()).isNull();
    }

    // --- HTTP ---

    @Test
    void asksOncePerListingWithBrowserHeadersAndAnswersByIsin() {
        server.expect(requestTo(QUOTE_URL + "VALL:LON?hl=en"))
                .andExpect(header(HttpHeaders.USER_AGENT, containsString("Mozilla/5.0")))
                .andExpect(header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andRespond(withSuccess(fixture("google-finance-vall-lon.html"), MediaType.TEXT_HTML));
        server.expect(requestTo(QUOTE_URL + "CSPX:AMS?hl=en"))
                .andRespond(withSuccess(fixture("google-finance-not-found.html"), MediaType.TEXT_HTML));

        Map<String, Quote> quotes = provider(Duration.ZERO)
                .latest(List.of(
                        target("GB00VALL0001", "VALL.L"),
                        target("IE00NOSYMBOL", null), // not asked
                        target("IE00NOLIST01", "XYZ.XX"), // not asked
                        target("IE00CSPX0001", "CSPX.AS"),
                        target("GB00VALL0002", "VALL:LON"))); // same listing: asked once

        assertThat(quotes).containsOnlyKeys("GB00VALL0001", "GB00VALL0002");
        Quote quote = quotes.get("GB00VALL0001");
        assertThat(quote.key()).isEqualTo("GB00VALL0001");
        assertThat(quote.price()).isEqualByComparingTo("3.566");
        assertThat(quote.source()).isEqualTo("GOOGLE:LON");
        server.verify();
    }

    @Test
    void redirectsErrorsAndBadPagesMeanNoQuoteForThatListingOnly() {
        server.expect(requestTo(QUOTE_URL + "AAA:AMS?hl=en"))
                .andRespond(withStatus(HttpStatus.FOUND)
                        .location(URI.create("https://consent.google.com/ml?continue=https://www.google.com/finance")));
        server.expect(requestTo(QUOTE_URL + "BBB:AMS?hl=en")).andRespond(withServerError());
        server.expect(requestTo(QUOTE_URL + "CCC:AMS?hl=en"))
                .andRespond(withSuccess("<html>nothing here</html>", MediaType.TEXT_HTML));
        server.expect(requestTo(QUOTE_URL + "DDD:AMS?hl=en")).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(QUOTE_URL + "VALL:LON?hl=en"))
                .andRespond(withSuccess(fixture("google-finance-vall-lon.html"), MediaType.TEXT_HTML));

        Map<String, Quote> quotes = provider(Duration.ZERO)
                .latest(List.of(
                        target("A", "AAA.AS"),
                        target("B", "BBB.AS"),
                        target("C", "CCC.AS"),
                        target("D", "DDD.AS"),
                        target("V", "VALL.L")));

        assertThat(quotes).containsOnlyKeys("V");
        server.verify();
    }

    // The mock server fails the test on any request not expected, so these also check what is not asked.
    @Test
    void aRateLimitStopsAskingNowAndForAWhile() {
        server.expect(requestTo(QUOTE_URL + "AAA:AMS?hl=en")).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        GoogleFinancePriceProvider provider = provider(Duration.ZERO);

        assertThat(provider.latest(List.of(target("A", "AAA.AS"), target("V", "VALL.L"))))
                .isEmpty();
        assertThat(provider.latest(List.of(target("V", "VALL.L")))).isEmpty(); // still backing off
        server.verify();
    }

    @Test
    void aNetworkErrorStopsAskingForTheRestOfTheCall() {
        server.expect(requestTo(QUOTE_URL + "AAA:AMS?hl=en")).andRespond(withException(new IOException("timed out")));

        assertThat(provider(Duration.ZERO).latest(List.of(target("A", "AAA.AS"), target("V", "VALL.L"))))
                .isEmpty();
        server.verify();
    }

    /** A clock the test moves forward. */
    static final class MovableClock extends Clock {
        private Instant now;

        MovableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @Test
    void listingsGoogleDoesNotKnowAreNotAskedAgainForAnHour() {
        String noDs2 = fixture("google-finance-vall-lon.html").replace("key: 'ds:2'", "key: 'ds:99'");
        server.expect(requestTo(QUOTE_URL + "CSPX:AMS?hl=en"))
                .andRespond(withSuccess(fixture("google-finance-not-found.html"), MediaType.TEXT_HTML));
        server.expect(requestTo(QUOTE_URL + "XUSE:LON?hl=en")).andRespond(withSuccess(noDs2, MediaType.TEXT_HTML));
        MovableClock clock = new MovableClock(CLOCK.instant());
        GoogleFinancePriceProvider provider = new GoogleFinancePriceProvider(builder.build(), Duration.ZERO, clock);
        List<PriceTarget> unknown = List.of(target("C", "CSPX.AS"), target("X", "XUSE.L"));

        assertThat(provider.latest(unknown)).isEmpty();
        server.verify();

        // Within the hour: no request at all for them (the mock server fails on any), only for the new listing.
        server.reset();
        server.expect(requestTo(QUOTE_URL + "VALL:LON?hl=en"))
                .andRespond(withSuccess(fixture("google-finance-vall-lon.html"), MediaType.TEXT_HTML));
        clock.advance(GoogleFinancePriceProvider.UNKNOWN_LISTING_TTL.minusSeconds(1));
        List<PriceTarget> withKnown = List.of(target("C", "CSPX.AS"), target("X", "XUSE.L"), target("V", "VALL.L"));
        assertThat(provider.latest(withKnown)).containsOnlyKeys("V");
        server.verify();

        // After the hour Google is asked again.
        server.reset();
        server.expect(requestTo(QUOTE_URL + "CSPX:AMS?hl=en"))
                .andRespond(withSuccess(fixture("google-finance-not-found.html"), MediaType.TEXT_HTML));
        server.expect(requestTo(QUOTE_URL + "XUSE:LON?hl=en")).andRespond(withSuccess(noDs2, MediaType.TEXT_HTML));
        clock.advance(Duration.ofSeconds(1));
        assertThat(provider.latest(unknown)).isEmpty();
        server.verify();
    }

    @Test
    void errorsAreNotRememberedAsUnknownListings() {
        MovableClock clock = new MovableClock(CLOCK.instant());
        GoogleFinancePriceProvider provider = new GoogleFinancePriceProvider(builder.build(), Duration.ZERO, clock);
        List<PriceTarget> targets = List.of(target("A", "AAA.AS"), target("B", "BBB.AS"), target("C", "CCC.AS"));
        for (int call = 0; call < 2; call++) {
            server.reset();
            server.expect(requestTo(QUOTE_URL + "AAA:AMS?hl=en"))
                    .andRespond(withStatus(HttpStatus.FOUND).location(URI.create("https://consent.google.com/ml")));
            server.expect(requestTo(QUOTE_URL + "BBB:AMS?hl=en")).andRespond(withServerError());
            server.expect(requestTo(QUOTE_URL + "CCC:AMS?hl=en"))
                    .andRespond(withSuccess("<html>nothing here</html>", MediaType.TEXT_HTML));

            assertThat(provider.latest(targets)).isEmpty();
            server.verify(); // asked again on the second call
        }
        for (int call = 0; call < 2; call++) {
            server.reset();
            server.expect(requestTo(QUOTE_URL + "AAA:AMS?hl=en"))
                    .andRespond(withException(new IOException("timed out")));

            assertThat(provider.latest(List.of(target("A", "AAA.AS")))).isEmpty();
            server.verify();
        }
    }

    @Test
    void gzippedPagesAreRead() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write(fixture("google-finance-vall-lon.html").getBytes(StandardCharsets.UTF_8));
        }
        server.expect(requestTo(QUOTE_URL + "VALL:LON?hl=en"))
                .andExpect(header(HttpHeaders.ACCEPT_ENCODING, "gzip"))
                .andRespond(withSuccess(bytes.toByteArray(), MediaType.TEXT_HTML)
                        .header(HttpHeaders.CONTENT_ENCODING, "gzip"));

        assertThat(provider(Duration.ZERO).latest(List.of(target("V", "VALL.L"))))
                .containsOnlyKeys("V");
        server.verify();
    }

    @Test
    void requestsAreSpacedApart() {
        server.expect(requestTo(QUOTE_URL + "AAA:AMS?hl=en"))
                .andRespond(withSuccess(fixture("google-finance-not-found.html"), MediaType.TEXT_HTML));
        server.expect(requestTo(QUOTE_URL + "BBB:AMS?hl=en"))
                .andRespond(withSuccess(fixture("google-finance-not-found.html"), MediaType.TEXT_HTML));
        GoogleFinancePriceProvider provider = provider(Duration.ofMillis(300));

        long start = System.nanoTime();
        provider.latest(List.of(target("A", "AAA.AS"), target("B", "BBB.AS")));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(300));
        server.verify();
    }

    @Test
    void historyAndSearchAreNotOffered() {
        GoogleFinancePriceProvider provider = provider(Duration.ZERO);

        assertThat(provider.providesHistory()).isFalse();
        assertThat(provider.search("IE00B4L5Y983")).isEmpty();
        assertThat(provider.key()).isEqualTo(PriceKey.ISIN);
    }
}
