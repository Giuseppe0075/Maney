package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Parsing against a hand-written ECB feed; no real network calls. */
class EcbFxRateProviderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-10T15:45:00Z"), ZoneOffset.UTC);

    private static List<ReferenceRate> parse(String xml, LocalDate from) {
        return EcbFxRateProvider.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), from);
    }

    @Test
    void readsTheRatesOfEachDayFromTheStartDate() {
        List<ReferenceRate> rates = parse(YahooPriceProviderTest.fixture("ecb-hist.xml"), LocalDate.of(2026, 12, 8));

        assertThat(rates).hasSize(8);
        assertThat(rates)
                .contains(
                        new ReferenceRate(LocalDate.of(2026, 12, 9), "USD", new BigDecimal("1.0832")),
                        new ReferenceRate(LocalDate.of(2026, 12, 8), "GBP", new BigDecimal("0.8498")));
        assertThat(rates).noneMatch(r -> r.date().isBefore(LocalDate.of(2026, 12, 8)));
    }

    @Test
    void refusesDocumentTypeDeclarations() {
        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE Cube [<!ENTITY xxe SYSTEM "file:///etc/hostname">]>
                <Cube><Cube time="2026-12-09"><Cube currency="&xxe;" rate="1.0"/></Cube></Cube>""";

        assertThatThrownBy(() -> parse(xxe, LocalDate.of(2026, 1, 1)))
                .isInstanceOf(MarketDataUnavailableException.class);
    }

    @Test
    void picksTheSmallestFeedThatCoversThePeriod() {
        RestClient.Builder builder = EcbFxRateProvider.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        String feed = YahooPriceProviderTest.fixture("ecb-hist.xml");
        server.expect(requestTo(EcbFxRateProvider.BASE_URL + "/eurofxref-daily.xml"))
                .andRespond(withSuccess(feed, MediaType.TEXT_XML));
        server.expect(requestTo(EcbFxRateProvider.BASE_URL + "/eurofxref-hist-90d.xml"))
                .andRespond(withSuccess(feed, MediaType.TEXT_XML));
        server.expect(requestTo(EcbFxRateProvider.BASE_URL + "/eurofxref-hist.xml"))
                .andRespond(withSuccess(feed, MediaType.TEXT_XML));
        EcbFxRateProvider provider = new EcbFxRateProvider(builder.build(), CLOCK);

        assertThat(provider.rates(LocalDate.of(2026, 12, 10))).isEmpty(); // nothing in the fixture is that recent
        assertThat(provider.rates(LocalDate.of(2026, 12, 1))).hasSize(12);
        assertThat(provider.rates(LocalDate.of(2024, 1, 1))).hasSize(12);
        server.verify();
    }
}
