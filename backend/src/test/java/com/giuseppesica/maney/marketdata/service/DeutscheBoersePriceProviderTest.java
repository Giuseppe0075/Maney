package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.giuseppesica.maney.marketdata.service.DeutscheBoersePriceProvider.Venue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Against a hand-trimmed copy of real Deutsche Börse post-trade data (a listing and one Xetra minute, plus a few edge
 * rows); no real network calls.
 */
class DeutscheBoersePriceProviderTest {

    private static final String BASE = DeutscheBoersePriceProvider.BASE_URL;
    private static final String IWDA = "IE00B4L5Y983";
    private static final String ENER = "DE000ENER6Y0";

    static byte[] gzip(String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }

    private static byte[] tradesFile() {
        return gzip(YahooPriceProviderTest.fixture("deutsche-boerse-trades.ndjson"));
    }

    private static Map<String, Quote> read(byte[] gzip) {
        Map<String, Quote> trades = new HashMap<>();
        DeutscheBoersePriceProvider.readTrades(new ByteArrayInputStream(gzip), "XETR", trades);
        return trades;
    }

    @Test
    void theListingGivesThisVenuesFilesNewestFirst() {
        byte[] listing =
                YahooPriceProviderTest.fixture("deutsche-boerse-listing.json").getBytes(StandardCharsets.UTF_8);

        assertThat(DeutscheBoersePriceProvider.parseListing(listing, Venue.XETR))
                .containsExactly(
                        "DETR-posttrade-2026-12-10T15_34.json.gz",
                        "DETR-posttrade-2026-12-10T15_33.json.gz",
                        "DETR-posttrade-2026-12-10T15_32.json.gz",
                        "DETR-posttrade-2026-12-09T23_59.json.gz");
        assertThat(DeutscheBoersePriceProvider.parseListing(listing, Venue.XFRA))
                .containsExactly("DFRA-posttrade-2026-12-10T15_34.json.gz");
    }

    @Test
    void onlyFilesNewerThanTheLastProcessedAreFetchedOldestFirst() {
        List<String> listing = List.of("F-15_34", "F-15_33", "F-15_32", "F-15_31");

        assertThat(DeutscheBoersePriceProvider.filesToFetch(listing, null, 2)).containsExactly("F-15_33", "F-15_34");
        assertThat(DeutscheBoersePriceProvider.filesToFetch(listing, "F-15_32", 20))
                .containsExactly("F-15_33", "F-15_34");
        assertThat(DeutscheBoersePriceProvider.filesToFetch(listing, "F-15_34", 20))
                .isEmpty();
    }

    @Test
    void keepsTheLastTradeOfEachIsinAndSkipsWhatIsNotAPricePerUnit() {
        Map<String, Quote> trades = read(tradesFile());

        assertThat(trades).containsOnlyKeys(IWDA, ENER, "IE00BDT6FR16"); // the PERC bond and broken rows are skipped
        Quote iwda = trades.get(IWDA);
        assertThat(iwda.price()).isEqualByComparingTo("127.31");
        assertThat(iwda.currency()).isEqualTo("EUR");
        assertThat(iwda.quotedAt()).isEqualTo(Instant.parse("2026-12-10T15:34:51.120Z"));
        assertThat(iwda.source()).isEqualTo("XETR");
        assertThat(iwda.previousClose()).isNull();
        // By trade time, not by position in the file.
        assertThat(trades.get(ENER).price()).isEqualByComparingTo("125.96");
        assertThat(trades.get("IE00BDT6FR16").currency()).isEqualTo("USD");
    }

    @Test
    void emptyFilesHaveNoTradesAndOtherFilesAreRefused() {
        assertThat(read(new byte[0])).isEmpty();
        assertThat(read(gzip(""))).isEmpty();
        assertThatThrownBy(() -> read("plain text".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(MarketDataUnavailableException.class);
    }

    @Test
    void downloadsOnlyNewFilesAndRemembersTheLastTrades() {
        RestClient.Builder builder = DeutscheBoersePriceProvider.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        String listing = YahooPriceProviderTest.fixture("deutsche-boerse-listing.json");
        server.expect(requestTo(BASE + "/DETR-posttrade"))
                .andExpect(header("User-Agent", containsString("Maney")))
                .andRespond(withSuccess(listing, MediaType.TEXT_HTML)); // sic: the listing is served as text/html
        for (String minute : List.of("2026-12-09T23_59", "2026-12-10T15_32", "2026-12-10T15_33")) {
            server.expect(requestTo(BASE + "/download/DETR-posttrade-" + minute + ".json.gz"))
                    .andRespond(withSuccess(gzip(""), MediaType.APPLICATION_OCTET_STREAM));
        }
        server.expect(requestTo(BASE + "/download/DETR-posttrade-2026-12-10T15_34.json.gz"))
                .andRespond(withSuccess(tradesFile(), MediaType.APPLICATION_OCTET_STREAM));
        server.expect(requestTo(BASE + "/DETR-posttrade")).andRespond(withSuccess(listing, MediaType.TEXT_HTML));
        DeutscheBoersePriceProvider provider = new DeutscheBoersePriceProvider(builder.build());

        Map<String, Quote> first = provider.latest(List.of(IWDA, ENER));
        Map<String, Quote> second = provider.latest(List.of(IWDA)); // nothing new to download

        assertThat(first).containsOnlyKeys(IWDA, ENER);
        assertThat(first.get(IWDA).price()).isEqualByComparingTo("127.31");
        assertThat(second.get(IWDA)).isEqualTo(first.get(IWDA));
        server.verify();
    }

    @Test
    void isinsNotTradedOnXetraComeFromFrankfurtThenTradegate() {
        RestClient.Builder builder = DeutscheBoersePriceProvider.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(BASE + "/DETR-posttrade")).andRespond(withServerError()); // Xetra down: go on
        server.expect(requestTo(BASE + "/DFRA-posttrade")).andRespond(withSuccess("""
                        {"CurrentFiles":["DFRA-posttrade-2026-12-10T17_53.json.gz"]}""", MediaType.TEXT_HTML));
        server.expect(requestTo(BASE + "/download/DFRA-posttrade-2026-12-10T17_53.json.gz"))
                .andRespond(withSuccess(gzip("""
                                {"instrumentIdentificationCode":"LU0290358497","price":148.08,"priceCurrency":"EUR","priceNotation":"MONE","tradingDateAndTime":"2026-12-10T17:53:04.102725976Z","venueOfExecution":"FRAA"}
                                """), MediaType.APPLICATION_OCTET_STREAM));

        Map<String, Quote> quotes = new DeutscheBoersePriceProvider(builder.build()).latest(List.of("LU0290358497"));

        assertThat(quotes.get("LU0290358497").source()).isEqualTo("XFRA");
        assertThat(quotes.get("LU0290358497").price()).isEqualByComparingTo("148.08");
        server.verify(); // Tradegate was not asked
    }

    @Test
    void searchFindsAnIsinInTheRecentFilesOnly() {
        RestClient.Builder builder = DeutscheBoersePriceProvider.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(BASE + "/DETR-posttrade")).andRespond(withSuccess("""
                        {"CurrentFiles":["DETR-posttrade-2026-12-10T15_34.json.gz"]}""", MediaType.TEXT_HTML));
        server.expect(requestTo(BASE + "/download/DETR-posttrade-2026-12-10T15_34.json.gz"))
                .andRespond(withSuccess(tradesFile(), MediaType.APPLICATION_OCTET_STREAM));
        DeutscheBoersePriceProvider provider = new DeutscheBoersePriceProvider(builder.build());

        assertThat(provider.search(" ie00b4l5y983 "))
                .containsExactly(new InstrumentCandidate(null, null, "Xetra", null, "EUR"));
        assertThat(provider.search("iShares Core MSCI World")).isEmpty(); // no search API, no request
        server.verify();
    }

    @Test
    void searchFailsOnlyWhenNoVenueAnswers() {
        RestClient.Builder builder = DeutscheBoersePriceProvider.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        for (String prefix : List.of("DETR", "DFRA", "DGAT")) {
            server.expect(requestTo(BASE + "/" + prefix + "-posttrade")).andRespond(withServerError());
        }

        assertThatThrownBy(() -> new DeutscheBoersePriceProvider(builder.build()).search(IWDA))
                .isInstanceOf(MarketDataUnavailableException.class);
    }

    @Test
    void anOversizedListingIsRefused() {
        RestClient.Builder builder = DeutscheBoersePriceProvider.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        byte[] huge = new byte[5 * 1024 * 1024 + 1];
        for (String prefix : List.of("DETR", "DFRA", "DGAT")) {
            server.expect(requestTo(BASE + "/" + prefix + "-posttrade"))
                    .andRespond(withSuccess(huge, MediaType.TEXT_HTML));
        }

        assertThatThrownBy(() -> new DeutscheBoersePriceProvider(builder.build()).search(IWDA))
                .isInstanceOf(MarketDataUnavailableException.class);
    }

    @Test
    void thereIsNoHistory() {
        DeutscheBoersePriceProvider provider =
                new DeutscheBoersePriceProvider(RestClient.builder().build());

        assertThat(provider.providesHistory()).isFalse();
        assertThat(provider.history(IWDA, LocalDate.of(2024, 1, 1))).isEmpty();
        assertThat(provider.key()).isEqualTo(PriceKey.ISIN);
    }
}
