package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Parsing against hand-written fixtures of Yahoo's v8 chart and v1 search responses; no real network calls. */
class YahooPriceProviderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-10T14:30:00Z"), ZoneOffset.UTC);

    static String fixture(String name) {
        try (InputStream in = YahooPriceProviderTest.class.getResourceAsStream("/marketdata/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void quoteComesFromTheChartMeta() {
        Quote quote = YahooPriceProvider.parseQuote(fixture("yahoo-chart-quote.json"), "IWDA.AS");

        assertThat(quote.key()).isEqualTo("IWDA.AS");
        assertThat(quote.price()).isEqualByComparingTo("112.345");
        assertThat(quote.currency()).isEqualTo("EUR");
        assertThat(quote.previousClose()).isEqualByComparingTo("111.9"); // previousClose wins over chartPreviousClose
        assertThat(quote.quotedAt()).isEqualTo(Instant.parse("2026-12-10T14:21:37Z"));
    }

    @Test
    void pencePricesAreConvertedToPounds() {
        Quote quote = YahooPriceProvider.parseQuote(fixture("yahoo-chart-quote-pence.json"), "VUSA.L");

        assertThat(quote.currency()).isEqualTo("GBP");
        assertThat(quote.price()).isEqualByComparingTo("90.125");
        assertThat(quote.previousClose()).isEqualByComparingTo("89.90"); // from chartPreviousClose
    }

    @Test
    void otherMinorUnitsAreRefusedRatherThanStored100TimesTooHigh() {
        String pence = fixture("yahoo-chart-quote-pence.json");
        for (String minorUnit : List.of("ZAc", "ILA")) {
            assertThatThrownBy(
                            () -> YahooPriceProvider.parseQuote(pence.replace("\"GBp\"", "\"" + minorUnit + "\""), "X"))
                    .isInstanceOf(MarketDataUnavailableException.class)
                    .hasMessageContaining(minorUnit);
        }
        assertThat(YahooPriceProvider.parseQuote(pence.replace("\"GBp\"", "\"GBX\""), "X")
                        .price())
                .isEqualByComparingTo("90.125");
    }

    @Test
    void symbolsAndQueriesAreEncodedInTheUrl() {
        RestClient.Builder builder = YahooPriceProvider.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(YahooPriceProvider.BASE_URL + "/v8/finance/chart/A%2FB%3Fx%23?interval=1d&range=1d"))
                .andRespond(withSuccess(fixture("yahoo-chart-quote.json"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(YahooPriceProvider.BASE_URL
                        + "/v1/finance/search?q=a%26b%3Dc&quotesCount=10&newsCount=0&listsCount=0"))
                .andRespond(withSuccess(fixture("yahoo-search.json"), MediaType.APPLICATION_JSON));
        YahooPriceProvider provider = new YahooPriceProvider(builder.build(), CLOCK);

        assertThat(provider.latest(List.of(new PriceTarget("A/B?x#", "EUR")))).containsOnlyKeys("A/B?x#");
        assertThat(provider.search("a&b=c")).hasSize(3);
        server.verify();
    }

    @Test
    void historySkipsDaysWithoutACloseAndKeepsTheLastBarOfEachDay() {
        List<DailyClose> history = YahooPriceProvider.parseHistory(
                fixture("yahoo-chart-history.json"), "IWDA.AS", LocalDate.of(2026, 12, 4));

        assertThat(history)
                .extracting(DailyClose::date)
                .containsExactly(LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 9));
        assertThat(history.get(0).close()).isEqualByComparingTo("110.87");
        assertThat(history.get(2).close()).isEqualByComparingTo("111.9"); // the live bar replaces the daily one
        assertThat(history).allMatch(c -> c.currency().equals("EUR"));
    }

    @Test
    void anUnknownSymbolIsAnError() {
        assertThatThrownBy(() -> YahooPriceProvider.parseQuote(fixture("yahoo-chart-error.json"), "NOPE.XX"))
                .isInstanceOf(MarketDataUnavailableException.class)
                .hasMessageContaining("delisted");
        assertThatThrownBy(() -> YahooPriceProvider.parseQuote("<html>rate limited</html>", "IWDA.AS"))
                .isInstanceOf(MarketDataUnavailableException.class);
    }

    @Test
    void searchListsTheListingsWithASymbol() {
        List<InstrumentCandidate> candidates = YahooPriceProvider.parseSearch(fixture("yahoo-search.json"));

        assertThat(candidates)
                .containsExactly(
                        new InstrumentCandidate(
                                "IWDA.AS", "iShares Core MSCI World UCITS ETF USD (Acc)", "Amsterdam", "ETF", null),
                        new InstrumentCandidate("SWDA.L", "ISHARES III PLC CORE MSCI WORLD", "London", "ETF", null),
                        new InstrumentCandidate(
                                "EUNL.DE", "iShares Core MSCI World UCITS ETF USD (Acc)", "XETRA", "ETF", null));
    }

    @Test
    void aFailingSymbolIsSkippedWithoutFailingTheOthers() {
        RestClient.Builder builder = YahooPriceProvider.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(startsWith(YahooPriceProvider.BASE_URL + "/v8/finance/chart/IWDA.AS?")))
                .andExpect(header("User-Agent", containsString("Mozilla/5.0")))
                .andRespond(withSuccess(fixture("yahoo-chart-quote.json"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(startsWith(YahooPriceProvider.BASE_URL + "/v8/finance/chart/NOPE.XX?")))
                .andRespond(withResourceNotFound()
                        .body(fixture("yahoo-chart-error.json"))
                        .contentType(MediaType.APPLICATION_JSON));
        server.expect(requestTo(startsWith(YahooPriceProvider.BASE_URL + "/v8/finance/chart/VUSA.L?")))
                .andRespond(withSuccess(fixture("yahoo-chart-quote-pence.json"), MediaType.APPLICATION_JSON));

        Map<String, Quote> quotes = new YahooPriceProvider(builder.build(), CLOCK)
                .latest(Stream.of("IWDA.AS", "NOPE.XX", "VUSA.L")
                        .map(s -> new PriceTarget(s, "EUR"))
                        .toList());

        assertThat(quotes).containsOnlyKeys("IWDA.AS", "VUSA.L");
        assertThat(quotes.get("VUSA.L").price()).isEqualByComparingTo(new BigDecimal("90.125"));
        server.verify();
    }

    @Test
    void historyAsksForDailyBarsFromTheStartDate() {
        RestClient.Builder builder = YahooPriceProvider.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        long from = LocalDate.of(2026, 12, 4).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        server.expect(requestTo(allOf(
                        startsWith(YahooPriceProvider.BASE_URL + "/v8/finance/chart/IWDA.AS?"),
                        containsString("interval=1d"),
                        containsString("period1=" + from),
                        containsString("period2=" + CLOCK.instant().getEpochSecond()))))
                .andRespond(withSuccess(fixture("yahoo-chart-history.json"), MediaType.APPLICATION_JSON));

        List<DailyClose> history =
                new YahooPriceProvider(builder.build(), CLOCK).history("IWDA.AS", LocalDate.of(2026, 12, 4));

        assertThat(history).hasSize(3);
        server.verify();
    }

    @Test
    void anUnreachableProviderFailsTheSearch() {
        RestClient.Builder builder = YahooPriceProvider.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(startsWith(YahooPriceProvider.BASE_URL + "/v1/finance/search?q=IE00B4L5Y983")))
                .andRespond(withServerError());

        assertThatThrownBy(() -> new YahooPriceProvider(builder.build(), CLOCK).search("IE00B4L5Y983"))
                .isInstanceOf(MarketDataUnavailableException.class);
    }
}
