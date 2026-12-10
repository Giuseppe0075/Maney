package com.giuseppesica.maney.marketdata.service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * ECB euro foreign exchange reference rates. Uses the smallest feed that covers the requested period: the latest day
 * ({@code eurofxref-daily.xml}), the last 90 days ({@code eurofxref-hist-90d.xml}) or everything since 1999
 * ({@code eurofxref-hist.xml}, a few MB).
 */
public class EcbFxRateProvider implements FxRateProvider {

    static final String BASE_URL = "https://www.ecb.europa.eu/stats/eurofxref";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    // The full history is a few MB: give it more time to arrive than the connection.
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(60);
    private static final ZoneId ECB_ZONE = ZoneId.of("Europe/Berlin");
    // The 90-day feed holds 90 calendar days; keep a margin for when it was last regenerated.
    private static final int NINETY_DAY_FEED_DAYS = 85;

    private final RestClient http;
    private final Clock clock;

    EcbFxRateProvider(RestClient http, Clock clock) {
        this.http = http;
        this.clock = clock;
    }

    public static EcbFxRateProvider create(Clock clock) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        return new EcbFxRateProvider(
                configure(RestClient.builder()).requestFactory(requestFactory).build(), clock);
    }

    static RestClient.Builder configure(RestClient.Builder builder) {
        return builder.baseUrl(BASE_URL).defaultHeader(HttpHeaders.ACCEPT, "application/xml, text/xml");
    }

    @Override
    public List<ReferenceRate> rates(LocalDate from) {
        LocalDate today = LocalDate.now(clock.withZone(ECB_ZONE));
        String feed = !from.isBefore(today)
                ? "/eurofxref-daily.xml"
                : from.isAfter(today.minusDays(NINETY_DAY_FEED_DAYS))
                        ? "/eurofxref-hist-90d.xml"
                        : "/eurofxref-hist.xml";
        byte[] body;
        try {
            body = http.get().uri(feed).retrieve().body(byte[].class);
        } catch (RestClientException e) {
            throw new MarketDataUnavailableException("ECB request failed: " + e.getMessage(), e);
        }
        if (body == null) {
            throw new MarketDataUnavailableException("Empty response from the ECB");
        }
        return parse(new ByteArrayInputStream(body), from);
    }

    /**
     * Reads an ECB feed ({@code <Cube time="..."><Cube currency="USD" rate="1.08"/>...</Cube>}), keeping the days on
     * or after {@code from}. Pure function of the XML; DTDs and external entities are refused.
     */
    static List<ReferenceRate> parse(InputStream xml, LocalDate from) {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        List<ReferenceRate> rates = new ArrayList<>();
        try {
            XMLStreamReader reader = factory.createXMLStreamReader(xml);
            try {
                LocalDate day = null;
                while (reader.hasNext()) {
                    if (reader.next() != XMLStreamConstants.START_ELEMENT || !"Cube".equals(reader.getLocalName())) {
                        continue;
                    }
                    String time = reader.getAttributeValue(null, "time");
                    if (time != null) {
                        day = LocalDate.parse(time);
                        continue;
                    }
                    String currency = reader.getAttributeValue(null, "currency");
                    String rate = reader.getAttributeValue(null, "rate");
                    if (day != null && currency != null && rate != null && !day.isBefore(from)) {
                        if (!currency.matches("[A-Z]{3}")) {
                            throw new MarketDataUnavailableException(
                                    "Unexpected currency in the ECB feed: " + currency);
                        }
                        rates.add(new ReferenceRate(day, currency, new BigDecimal(rate)));
                    }
                }
            } finally {
                reader.close();
            }
        } catch (XMLStreamException | DateTimeParseException | NumberFormatException e) {
            throw new MarketDataUnavailableException("Unreadable ECB feed: " + e.getMessage(), e);
        }
        return rates;
    }
}
