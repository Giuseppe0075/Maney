package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** The HTTP side against a mock server (it fails the test on any request not expected): no real network calls. */
class ExposurePageFetcherTest {

    private static final String PAGE =
            "https://www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world";
    private static final String MOVED =
            "https://www.ishares.com/uk/individual/en/products/251882/ishares-core-msci-world-swda";

    private final RestClient.Builder builder = ExposurePageFetcher.configure(RestClient.builder());
    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();
    private final ExposurePageFetcher fetcher = new ExposurePageFetcher(builder.build(), Duration.ZERO);
    private final IsharesExposureSource source = new IsharesExposureSource();
    private final SourceRef ref =
            new SourceRef(ExposureIssuer.ISHARES, "uk/individual/251882", "ishares-core-msci-world");

    @Test
    void fetchesTheRebuiltUrlWithABrowserUserAgent() {
        server.expect(requestTo(PAGE))
                .andExpect(header(HttpHeaders.USER_AGENT, containsString("Mozilla/5.0")))
                .andExpect(header(HttpHeaders.ACCEPT, MediaType.TEXT_HTML_VALUE))
                .andExpect(header(HttpHeaders.ACCEPT_ENCODING, "gzip"))
                .andRespond(withSuccess("<html>page</html>", MediaType.TEXT_HTML));

        assertThat(fetcher.fetch(source, ref)).isEqualTo("<html>page</html>");
        server.verify();
    }

    @Test
    void gzippedPagesAreRead() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write("<html>zipped</html>".getBytes(StandardCharsets.UTF_8));
        }
        server.expect(requestTo(PAGE))
                .andRespond(withSuccess(bytes.toByteArray(), MediaType.TEXT_HTML)
                        .header(HttpHeaders.CONTENT_ENCODING, "gzip"));

        assertThat(fetcher.fetch(source, ref)).isEqualTo("<html>zipped</html>");
    }

    @Test
    void aRedirectToAnotherPageOfTheSameIssuerIsFollowedByRebuildingItsUrl() {
        // Relative, with a query: resolved, parsed with the same rules, and fetched without the query.
        server.expect(requestTo(PAGE))
                .andRespond(withStatus(HttpStatus.MOVED_PERMANENTLY)
                        .location(URI.create("/uk/individual/en/products/251882/ishares-core-msci-world-swda?x=1")));
        server.expect(requestTo(MOVED)).andRespond(withSuccess("<html>moved</html>", MediaType.TEXT_HTML));

        assertThat(fetcher.fetch(source, ref)).isEqualTo("<html>moved</html>");
        server.verify();
    }

    @Test
    void aRedirectElsewhereIsRefused() {
        server.expect(requestTo(PAGE))
                .andRespond(withStatus(HttpStatus.FOUND).location(URI.create("https://evil.test/steal")));

        assertThatThrownBy(() -> fetcher.fetch(source, ref))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The site redirected to a page Maney does not read (to evil.test)");
        server.verify();

        server.reset();
        server.expect(requestTo(PAGE))
                .andRespond(withStatus(HttpStatus.FOUND)
                        .location(URI.create("https://www.ishares.com/uk/individual/en/products/251882")));
        assertThatThrownBy(() -> fetcher.fetch(source, ref)).isInstanceOf(ExposureFetchException.class);
        server.reset();
        server.expect(requestTo(PAGE))
                .andRespond(withStatus(HttpStatus.FOUND)
                        .location(URI.create("http://www.ishares.com/uk/individual/en/products/251882/x")));
        assertThatThrownBy(() -> fetcher.fetch(source, ref)).isInstanceOf(ExposureFetchException.class);
    }

    @Test
    void moreThanThreeRedirectsFail() {
        for (int i = 0; i < 4; i++) {
            server.expect(requestTo(i % 2 == 0 ? PAGE : MOVED))
                    .andRespond(withStatus(HttpStatus.FOUND).location(URI.create(i % 2 == 0 ? MOVED : PAGE)));
        }

        assertThatThrownBy(() -> fetcher.fetch(source, ref))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The site redirected more than 3 times");
        server.verify(); // the 4th redirect is not followed
    }

    @Test
    void httpErrorsHaveClearMessages() {
        expectFailure(withStatus(HttpStatus.FORBIDDEN), "The site blocked the request (HTTP 403)");
        expectFailure(withStatus(HttpStatus.NOT_FOUND), "The fund page no longer exists (HTTP 404)");
        expectFailure(withStatus(HttpStatus.GONE), "The fund page no longer exists (HTTP 410)");
        expectFailure(withStatus(HttpStatus.TOO_MANY_REQUESTS), "The site is busy, try again later (HTTP 429)");
        expectFailure(withStatus(HttpStatus.INTERNAL_SERVER_ERROR), "The site answered HTTP 500");
        expectFailure(withStatus(HttpStatus.FOUND), "The site answered HTTP 302"); // no Location
        expectFailure(withException(new IOException("timed out")), "Could not reach www.ishares.com");
    }

    @Test
    void pagesOverEightMegabytesAreRefused() {
        server.expect(requestTo(PAGE))
                .andRespond(withSuccess(new byte[ExposurePageFetcher.MAX_PAGE_BYTES + 1], MediaType.TEXT_HTML));

        assertThatThrownBy(() -> fetcher.fetch(source, ref))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The page is larger than 8 MB");
    }

    @Test
    void aSmallGzipBodyExpandingPastEightMegabytesIsRefused() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write(new byte[ExposurePageFetcher.MAX_PAGE_BYTES + 1]);
        }
        assertThat(bytes.size()).isLessThan(100_000);
        server.expect(requestTo(PAGE))
                .andRespond(withSuccess(bytes.toByteArray(), MediaType.TEXT_HTML)
                        .header(HttpHeaders.CONTENT_ENCODING, "gzip"));

        assertThatThrownBy(() -> fetcher.fetch(source, ref))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The page is larger than 8 MB");
    }

    @Test
    void aCorruptGzipBodyCannotBeDecoded() throws IOException {
        server.expect(requestTo(PAGE))
                .andRespond(withSuccess("not gzip at all", MediaType.TEXT_HTML)
                        .header(HttpHeaders.CONTENT_ENCODING, "gzip"));
        assertThatThrownBy(() -> fetcher.fetch(source, ref))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The page could not be decoded");

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write("<html>a page cut short</html>".repeat(100).getBytes(StandardCharsets.UTF_8));
        }
        byte[] truncated = java.util.Arrays.copyOf(bytes.toByteArray(), bytes.size() / 2);
        server.reset();
        server.expect(requestTo(PAGE))
                .andRespond(withSuccess(truncated, MediaType.TEXT_HTML).header(HttpHeaders.CONTENT_ENCODING, "gzip"));
        assertThatThrownBy(() -> fetcher.fetch(source, ref))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The page could not be decoded");
    }

    @Test
    void requestsAreSpacedOut() {
        RestClient.Builder slowBuilder = ExposurePageFetcher.configure(RestClient.builder());
        MockRestServiceServer slowServer =
                MockRestServiceServer.bindTo(slowBuilder).build();
        ExposurePageFetcher spaced = new ExposurePageFetcher(slowBuilder.build(), Duration.ofMillis(300));
        slowServer.expect(requestTo(PAGE)).andRespond(withSuccess("a", MediaType.TEXT_HTML));
        slowServer.expect(requestTo(PAGE)).andRespond(withSuccess("b", MediaType.TEXT_HTML));

        long start = System.nanoTime();
        spaced.fetch(source, ref);
        spaced.fetch(source, ref);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(300));
    }

    @Test
    void invescoGetsManeysOwnNameAndItsDataRequestsFollowNoRedirect() {
        InvescoExposureSource invesco = new InvescoExposureSource();
        SourceRef fund = new SourceRef(ExposureIssuer.INVESCO, "uk", "invesco-ftse-all-world-ucits-etf-acc");
        URI data = URI.create("https://dng-api.invesco.com/cache/v1/accounts/en_GB/shareclasses/IE000716YHJ7"
                + "/weightedHoldings/fund?idType=isin&breakdown=country");
        server.expect(
                        requestTo(
                                "https://www.invesco.com/uk/en/financial-products/etfs/invesco-ftse-all-world-ucits-etf-acc.html"))
                .andExpect(header(HttpHeaders.USER_AGENT, ExposurePageFetcher.MANEY_USER_AGENT))
                .andExpect(header(HttpHeaders.ACCEPT, MediaType.ALL_VALUE))
                .andRespond(withSuccess("<html>page</html>", MediaType.TEXT_HTML));
        server.expect(requestTo(data.toString()))
                .andExpect(header(HttpHeaders.USER_AGENT, ExposurePageFetcher.MANEY_USER_AGENT))
                .andRespond(withSuccess("{\"isin\":\"IE000716YHJ7\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(data.toString()))
                .andRespond(withStatus(HttpStatus.FOUND).location(URI.create("https://evil.test/x")));
        server.expect(requestTo(data.toString())).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(fetcher.fetch(invesco, fund)).isEqualTo("<html>page</html>");
        assertThat(fetcher.fetchData(invesco, data)).isEqualTo("{\"isin\":\"IE000716YHJ7\"}");
        assertThatThrownBy(() -> fetcher.fetchData(invesco, data))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("The site redirected a data request");
        assertThatThrownBy(() -> fetcher.fetchData(invesco, data)).hasMessage("The site has no such data (HTTP 404)");
        server.verify();
    }

    @Test
    void justEtfsShowMoreCarriesThePagesSessionAndWicketHeaders() {
        JustEtfExposureSource justEtf = new JustEtfExposureSource();
        String data = "https://www.justetf.com/en/etf-profile.html"
                + "?0-1.0-holdingsSection-sectors-loadMoreSectors&isin=IE00B5BMR087&_wicket=1";
        server.expect(requestTo("https://www.justetf.com/en/etf-profile.html?isin=IE00B5BMR087"))
                .andExpect(header(HttpHeaders.USER_AGENT, ExposurePageFetcher.MANEY_USER_AGENT))
                .andRespond(withSuccess("<html>profile</html>", MediaType.TEXT_HTML)
                        .header(HttpHeaders.SET_COOKIE, "JSESSIONID=ABC123.node1; Path=/; Secure; HttpOnly")
                        .header(HttpHeaders.SET_COOKIE, "bad cookie=\"x; y\"; Path=/")
                        .header(HttpHeaders.SET_COOKIE, "AWSALB=q/w+e=; Path=/"));
        server.expect(requestTo(data))
                .andExpect(header(HttpHeaders.COOKIE, "JSESSIONID=ABC123.node1; AWSALB=q/w+e="))
                .andExpect(header("Wicket-Ajax", "true"))
                .andExpect(header("Wicket-Ajax-BaseURL", "en/etf-profile.html?isin=IE00B5BMR087"))
                .andExpect(header("X-Requested-With", "XMLHttpRequest"))
                .andRespond(withSuccess("<ajax-response/>", MediaType.TEXT_XML));

        ExposurePageFetcher.Page page = fetcher.fetchPage(justEtf, JustEtfExposureSource.refOf("IE00B5BMR087"));
        assertThat(page.body()).isEqualTo("<html>profile</html>");
        assertThat(fetcher.fetchData(justEtf, URI.create(data), page.cookies())).isEqualTo("<ajax-response/>");
        server.verify();
    }

    @Test
    void cookiesSetAlongARedirectAreKeptAndSent() {
        JustEtfExposureSource justEtf = new JustEtfExposureSource();
        String profile = "https://www.justetf.com/en/etf-profile.html?isin=IE00B5BMR087";
        server.expect(requestTo(profile))
                .andRespond(withStatus(HttpStatus.FOUND)
                        .location(URI.create("/de/etf-profile.html?isin=IE00B5BMR087"))
                        .header(HttpHeaders.SET_COOKIE, "JSESSIONID=first; Path=/")
                        .header(HttpHeaders.SET_COOKIE, "lang=de; Path=/"));
        server.expect(requestTo(profile))
                .andExpect(header(HttpHeaders.COOKIE, "JSESSIONID=first; lang=de"))
                .andRespond(withSuccess("<html>profile</html>", MediaType.TEXT_HTML)
                        .header(HttpHeaders.SET_COOKIE, "JSESSIONID=second; Path=/"));

        assertThat(fetcher.fetchPage(justEtf, JustEtfExposureSource.refOf("IE00B5BMR087"))
                        .cookies())
                .isEqualTo("JSESSIONID=second; lang=de");
        server.verify();
    }

    @Test
    void otherIssuersNeverGetOrSendCookies() {
        server.expect(requestTo(PAGE))
                .andRespond(withSuccess("<html>page</html>", MediaType.TEXT_HTML)
                        .header(HttpHeaders.SET_COOKIE, "session=1; Path=/"));

        assertThat(fetcher.fetchPage(source, ref).cookies()).isNull();
        server.verify();
    }

    @Test
    void aDataUrlTheSourceDoesNotAcceptIsNeverRequested() {
        // The mock server fails on any request: none is expected.
        assertThatThrownBy(() -> fetcher.fetchData(new InvescoExposureSource(), URI.create("https://evil.test/data")))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage("Maney does not read data from evil.test");
        assertThatThrownBy(() -> fetcher.fetchData(source, URI.create(PAGE)))
                .isInstanceOf(ExposureFetchException.class);
        server.verify();
    }

    private void expectFailure(org.springframework.test.web.client.ResponseCreator response, String message) {
        server.reset();
        server.expect(requestTo(PAGE)).andRespond(response);
        assertThatThrownBy(() -> fetcher.fetch(source, ref))
                .isInstanceOf(ExposureFetchException.class)
                .hasMessage(message);
        server.verify();
    }
}
