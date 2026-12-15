package com.giuseppesica.maney.marketdata.service;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Downloads issuer pages for the {@link ExposureSource}s (docs/exposure-sources.md, "Security"). Redirects are not
 * followed by the client: at most {@link #MAX_REDIRECTS} are followed here, and only to a page the same source accepts
 * (its URL rebuilt from the parsed parts); data requests ({@link ExposureSource#dataUrls}) follow none. 10 s timeouts,
 * answers capped at 8 MB after decompression, the browser User-Agent of the Google Finance provider or Maney's own name
 * as the source asks ({@link ExposureSource#browserUserAgent}), and requests at least {@code requestSpacing} apart
 * (redirect hops and data requests included), one at a time.
 */
public class ExposurePageFetcher {

    static final int MAX_REDIRECTS = 3;
    static final Duration TIMEOUT = Duration.ofSeconds(10);
    static final int MAX_PAGE_BYTES = 8 * 1024 * 1024;
    private static final String USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final Pattern COOKIE_PAIR = Pattern.compile("[A-Za-z0-9_.-]{1,64}=[A-Za-z0-9_.~+/=%-]{0,512}");
    static final String MANEY_USER_AGENT = "Maney (personal portfolio tracker)";

    private final RestClient http;
    private final Duration requestSpacing;
    private final Object paceLock = new Object();
    private long nextRequestNanos = System.nanoTime();

    public ExposurePageFetcher(RestClient http, Duration requestSpacing) {
        this.http = http;
        this.requestSpacing = requestSpacing;
    }

    public static ExposurePageFetcher create(Duration requestSpacing) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(TIMEOUT);
        return new ExposurePageFetcher(
                configure(RestClient.builder()).requestFactory(requestFactory).build(), requestSpacing);
    }

    /** Headers; shared with tests, which bind a mock server to the builder. */
    static RestClient.Builder configure(RestClient.Builder builder) {
        return builder.defaultHeader(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .defaultHeader(HttpHeaders.ACCEPT_ENCODING, "gzip");
    }

    /**
     * The page of {@code ref}, as text.
     *
     * @throws ExposureFetchException if the site cannot be reached, blocks the request, the page is gone, it redirects
     *     elsewhere or too often, or the page is too large
     */
    public String fetch(ExposureSource source, SourceRef ref) {
        return fetchPage(source, ref).body();
    }

    /** A page and, when its source {@link ExposureSource#keepsSession keeps the session}, the cookies it set. */
    public record Page(String body, String cookies) {}

    /** As {@link #fetch}, with the page's session cookies for its data requests. */
    public Page fetchPage(ExposureSource source, SourceRef ref) {
        URI url = source.url(ref);
        // Cookies set along the redirects count too: they are all on the source's own host.
        String cookies = null;
        for (int redirects = 0; ; redirects++) {
            Answer answer = get(source, url, false, cookies);
            if (source.keepsSession()) {
                cookies = merge(cookies, answer.cookies());
            }
            if (answer.body() != null) {
                return new Page(answer.body(), cookies);
            }
            if (isNotFound(source, url, answer.location())) {
                throw new ExposureNoDataException("The site does not know this fund");
            }
            if (redirects == MAX_REDIRECTS) {
                throw new ExposureFetchException("The site redirected more than " + MAX_REDIRECTS + " times");
            }
            url = source.url(redirectTarget(source, url, answer.location()));
        }
    }

    /**
     * One of the source's data requests, as text.
     *
     * @throws ExposureFetchException if the source does not accept the URL as its data request (nothing is sent), or as
     *     {@link #fetch}; a redirect is an error
     */
    public String fetchData(ExposureSource source, URI url) {
        return fetchData(source, url, null);
    }

    /** As {@link #fetchData(ExposureSource, URI)}, sending the page's session cookies if its source keeps them. */
    public String fetchData(ExposureSource source, URI url, String cookies) {
        if (!source.isDataUrl(url)) {
            throw new ExposureFetchException("Maney does not read data from " + (url == null ? "?" : url.getHost()));
        }
        Answer answer = get(source, url, true, source.keepsSession() ? cookies : null);
        if (answer.body() == null) {
            throw new ExposureFetchException("The site redirected a data request");
        }
        return answer.body();
    }

    private static boolean isNotFound(ExposureSource source, URI from, String location) {
        try {
            return source.isNotFoundRedirect(from.resolve(location.trim()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static SourceRef redirectTarget(ExposureSource source, URI from, String location) {
        Optional<SourceRef> next;
        try {
            next = source.parse(from.resolve(location.trim()));
        } catch (IllegalArgumentException e) {
            next = Optional.empty();
        }
        return next.orElseThrow(() -> new ExposureFetchException(
                "The site redirected to a page Maney does not read (" + hostOf(from, location) + ")"));
    }

    private static String hostOf(URI from, String location) {
        try {
            String host = from.resolve(location.trim()).getHost();
            return host == null ? "to an invalid address" : "to " + host;
        } catch (IllegalArgumentException e) {
            return "to an invalid address";
        }
    }

    private Answer get(ExposureSource source, URI url, boolean data, String cookies) {
        pace();
        boolean browser = source.browserUserAgent();
        try {
            return http.get()
                    .uri(url)
                    .header(HttpHeaders.USER_AGENT, browser ? USER_AGENT : MANEY_USER_AGENT)
                    .header(HttpHeaders.ACCEPT, browser ? MediaType.TEXT_HTML_VALUE : MediaType.ALL_VALUE)
                    .headers(headers -> {
                        if (data) {
                            source.dataHeaders(url).forEach(headers::set);
                        }
                        if (cookies != null && !cookies.isEmpty()) {
                            headers.set(HttpHeaders.COOKIE, cookies);
                        }
                    })
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 200) {
                            String encoding = response.getHeaders().getFirst(HttpHeaders.CONTENT_ENCODING);
                            return new Answer(
                                    read(response.getBody(), "gzip".equalsIgnoreCase(encoding)),
                                    null,
                                    cookies(response.getHeaders().get(HttpHeaders.SET_COOKIE)));
                        }
                        String location = response.getHeaders().getFirst(HttpHeaders.LOCATION);
                        if (status >= 300 && status < 400 && location != null) {
                            return new Answer(
                                    null,
                                    location,
                                    cookies(response.getHeaders().get(HttpHeaders.SET_COOKIE)));
                        }
                        if (status == 404 || status == 410) {
                            throw new ExposureNoDataException(
                                    data
                                            ? "The site has no such data (HTTP " + status + ")"
                                            : "The fund page no longer exists (HTTP " + status + ")");
                        }
                        throw new ExposureFetchException(
                                switch (status) {
                                    case 403 -> "The site blocked the request (HTTP 403)";
                                    case 429, 503 -> "The site is busy, try again later (HTTP " + status + ")";
                                    default -> "The site answered HTTP " + status;
                                });
                    });
        } catch (ResourceAccessException e) {
            throw new ExposureFetchException("Could not reach " + url.getHost());
        } catch (RestClientException e) {
            throw new ExposureFetchException("Unexpected answer from " + url.getHost());
        }
    }

    private static String read(InputStream body, boolean gzipped) throws IOException {
        byte[] bytes;
        if (gzipped) {
            try {
                bytes = new GZIPInputStream(body).readNBytes(MAX_PAGE_BYTES + 1);
            } catch (ZipException | EOFException e) {
                throw new ExposureFetchException("The page could not be decoded");
            }
        } else {
            bytes = body.readNBytes(MAX_PAGE_BYTES + 1);
        }
        if (bytes.length > MAX_PAGE_BYTES) {
            throw new ExposureFetchException("The page is larger than " + MAX_PAGE_BYTES / (1024 * 1024) + " MB");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private void pace() {
        synchronized (paceLock) {
            long wait = nextRequestNanos - System.nanoTime();
            if (wait > 0) {
                try {
                    Thread.sleep(Duration.ofNanos(wait));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new ExposureFetchException("Interrupted");
                }
            }
            nextRequestNanos = System.nanoTime() + requestSpacing.toNanos();
        }
    }

    /** The {@code name=value} pairs of {@code Set-Cookie} headers, plain tokens only, as one {@code Cookie} value. */
    static String cookies(List<String> setCookies) {
        if (setCookies == null) {
            return null;
        }
        List<String> pairs = new ArrayList<>();
        for (String header : setCookies) {
            String pair = header.split(";", 2)[0].trim();
            if (COOKIE_PAIR.matcher(pair).matches()) {
                pairs.add(pair);
            }
        }
        return pairs.isEmpty() ? null : String.join("; ", pairs);
    }

    /** {@code earlier} with {@code later}'s pairs added, a name set again keeping its later value. */
    static String merge(String earlier, String later) {
        if (earlier == null || later == null) {
            return later == null ? earlier : later;
        }
        java.util.Map<String, String> pairs = new java.util.LinkedHashMap<>();
        for (String pair : (earlier + "; " + later).split("; ")) {
            pairs.put(pair.substring(0, pair.indexOf('=')), pair);
        }
        return String.join("; ", pairs.values());
    }

    private record Answer(String body, String location, String cookies) {}
}
