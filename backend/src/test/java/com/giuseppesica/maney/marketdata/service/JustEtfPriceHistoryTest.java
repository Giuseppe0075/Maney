package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Parsing of invented chart answers, and the HTTP side against a mock server: no real call to justETF. */
class JustEtfPriceHistoryTest {

    private static final String ISIN = "IE00B5BMR087";
    private static final ZoneId ROME = ZoneId.of("Europe/Rome");
    // Tuesday 2026-12-15, 09:00 in Rome.
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-15T08:00:00Z"), ROME);
    private static final LocalDate FROM = LocalDate.of(2026, 12, 7);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);
    private static final String URL = "https://www.justetf.com/api/etfs/IE00B5BMR087/performance-chart?locale=en"
            + "&currency=EUR&valuesType=MARKET_VALUE&reduceData=false&includeDividends=false&dateFrom=2026-12-07";

    /** One point per calendar day, as justETF answers: the weekend repeats Friday's value. */
    private static final String ANSWER = """
            {"latestQuote":{"raw":10.61,"localized":"10.61"},"latestQuoteDate":"2026-12-15",
             "series":[
              {"date":"2026-12-04","value":{"raw":9.5,"localized":"9.50"}},
              {"date":"2026-12-07","value":{"raw":10.0,"localized":"10.00"}},
              {"date":"2026-12-08","value":{"raw":10.1234567,"localized":"10.12"}},
              {"date":"2026-12-11","value":{"raw":10.4,"localized":"10.40"}},
              {"date":"2026-12-12","value":{"raw":10.4,"localized":"10.40"}},
              {"date":"2026-12-13","value":{"raw":10.4,"localized":"10.40"}},
              {"date":"2026-12-14","value":{"raw":10.55,"localized":"10.55"}},
              {"date":"2026-12-15","value":{"raw":10.61,"localized":"10.61"}},
              {"date":"2026-12-16","value":{"raw":10.7,"localized":"10.70"}}
             ]}""";

    private final RestClient.Builder builder = ExposurePageFetcher.configure(RestClient.builder());
    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();
    private final JustEtfPriceHistory history = new JustEtfPriceHistory(
            new ExposurePageFetcher(builder.build(), Duration.ZERO), new JustEtfExposureSource(), ROME, CLOCK);

    @Test
    void keepsWeekdaysFromTheStartToYesterdayInEur() {
        List<DailyClose> closes = JustEtfPriceHistory.parse(ANSWER, FROM, TODAY);

        assertThat(closes)
                .extracting(DailyClose::date)
                .containsExactly(
                        LocalDate.of(2026, 12, 7),
                        LocalDate.of(2026, 12, 8),
                        LocalDate.of(2026, 12, 11),
                        LocalDate.of(2026, 12, 14));
        assertThat(closes).extracting(DailyClose::currency).containsOnly("EUR");
        assertThat(closes.get(1).close()).isEqualTo(new BigDecimal("10.1234567"));
        assertThat(closes.get(3).close()).isEqualByComparingTo("10.55");
    }

    @Test
    void aRepeatedDateKeepsItsLastValueAndTheResultIsSorted() {
        String json = """
                {"series":[{"date":"2026-12-09","value":{"raw":2}},{"date":"2026-12-08","value":{"raw":1}},
                           {"date":"2026-12-09","value":{"raw":3}}]}""";

        assertThat(JustEtfPriceHistory.parse(json, FROM, TODAY))
                .containsExactly(
                        new DailyClose(LocalDate.of(2026, 12, 8), new BigDecimal("1"), "EUR"),
                        new DailyClose(LocalDate.of(2026, 12, 9), new BigDecimal("3"), "EUR"));
    }

    @Test
    void anEmptyOrMissingSeriesIsNoHistory() {
        assertThat(JustEtfPriceHistory.parse("{\"series\":[]}", FROM, TODAY)).isEmpty();
        assertThat(JustEtfPriceHistory.parse("{\"latestQuote\":null}", FROM, TODAY))
                .isEmpty();
    }

    @Test
    void malformedAnswersFail() {
        for (String json : List.of(
                "<html>blocked</html>",
                "{\"series\":{}}",
                "{\"series\":[{\"value\":{\"raw\":1}}]}",
                "{\"series\":[{\"date\":\"15/12/2026\",\"value\":{\"raw\":1}}]}",
                "{\"series\":[{\"date\":\"2026-12-08\",\"value\":{\"raw\":\"1\"}}]}",
                "{\"series\":[{\"date\":\"2026-12-08\",\"value\":{}}]}",
                "{\"series\":[{\"date\":\"2026-12-08\",\"value\":{\"raw\":0}}]}",
                "{\"series\":[{\"date\":\"2026-12-08\",\"value\":{\"raw\":1e14}}]}")) {
            assertThatThrownBy(() -> JustEtfPriceHistory.parse(json, FROM, TODAY))
                    .as(json)
                    .isInstanceOf(MarketDataUnavailableException.class);
        }
    }

    @Test
    void asksTheChartApiInEurAndDropsToday() {
        server.expect(requestTo(URL))
                .andExpect(header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(header(HttpHeaders.USER_AGENT, ExposurePageFetcher.MANEY_USER_AGENT))
                .andRespond(withSuccess(ANSWER, MediaType.APPLICATION_JSON));

        assertThat(history.history(ISIN, FROM)).extracting(DailyClose::date).doesNotContain(TODAY);
        server.verify();
    }

    @Test
    void aFundJustEtfDoesNotKnowHasNoHistory() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(history.history(ISIN, FROM)).isEmpty();
    }

    @Test
    void serverErrorsAndBlocksAreUnavailable() {
        for (HttpStatus status : List.of(HttpStatus.INTERNAL_SERVER_ERROR, HttpStatus.FORBIDDEN)) {
            server.reset();
            server.expect(requestTo(URL)).andRespond(withStatus(status));

            assertThatThrownBy(() -> history.history(ISIN, FROM))
                    .as(status.toString())
                    .isInstanceOf(MarketDataUnavailableException.class);
        }
        assertThatThrownBy(() -> history.history("not an isin", FROM))
                .isInstanceOf(MarketDataUnavailableException.class);
    }

    @Test
    void theJustEtfSourceAcceptsExactlyTheHistoryRequests() {
        JustEtfExposureSource justEtf = new JustEtfExposureSource();
        assertThat(JustEtfPriceHistory.url(ISIN, FROM)).isEqualTo(URI.create(URL));
        assertThat(justEtf.isDataUrl(URI.create(URL))).isTrue();
        for (String other : List.of(
                URL.replace("currency=EUR", "currency=USD"),
                URL.replace("https://", "http://"),
                URL.replace("www.justetf.com", "www.justetf.com.evil.test"),
                URL + "&x=1",
                URL + "#top",
                URL.replace(ISIN, "IE00B5BMR08"),
                URL.replace("performance-chart", "quote"))) {
            assertThat(justEtf.isDataUrl(URI.create(other))).as(other).isFalse();
        }
    }
}
