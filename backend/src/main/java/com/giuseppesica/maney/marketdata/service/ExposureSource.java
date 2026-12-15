package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * An issuer whose product pages carry a fund's country and sector weights (docs/exposure-sources.md). Each source owns
 * its host and path rules: {@link #parse} accepts only its own pages, and {@link #url} rebuilds the URL from a constant
 * scheme and host plus the validated parts, so text a user pasted never reaches the HTTP client. A new issuer is one
 * more implementation.
 */
public interface ExposureSource {

    ExposureIssuer issuer();

    /** The page's parts, or empty when the URL is not one of this issuer's supported product pages. */
    Optional<SourceRef> parse(URI url);

    /**
     * The canonical page URL.
     *
     * @throws ExposureFetchException if the parts are not valid for this issuer
     */
    URI url(SourceRef ref);

    /**
     * Reads a page; pure, so it is tested on saved pages.
     *
     * @throws ExposureFetchException when the page has no ISIN or no exposure data at all
     */
    FetchedExposure read(String page, SourceRef ref);

    /**
     * Data the page loads by itself, to fetch after it (Invesco's pages call an API for their weights). Each URL is built
     * from constant parts plus values checked against strict patterns, and {@link #isDataUrl} must accept it. None by
     * default.
     */
    default List<URI> dataUrls(String page, SourceRef ref) {
        return List.of();
    }

    /** Whether {@code url} is one of this issuer's data requests (the fetcher refuses anything else). */
    default boolean isDataUrl(URI url) {
        return false;
    }

    /**
     * Reads a page with the answers to its {@link #dataUrls}, in their order, null where a request failed (which then
     * fails only its own dimension); pure, like {@link #read(String, SourceRef)}, which it calls by default.
     */
    default FetchedExposure read(String page, List<String> data, SourceRef ref) {
        return read(page, ref);
    }

    /**
     * Whether requests carry a browser User-Agent (iShares and Vanguard serve those), or Maney's own name (Invesco
     * refuses a browser name from a client that is not a browser).
     */
    default boolean browserUserAgent() {
        return true;
    }

    /**
     * Whether the data requests need the page's session: its cookies are then sent with them, to the same host only
     * (justETF's "Show more" is bound to the session that served the page).
     */
    default boolean keepsSession() {
        return false;
    }

    /**
     * Whether a redirect to {@code target} means the site does not know the fund (justETF sends an unknown ISIN to its
     * search page): the fetch then fails with {@link ExposureNoDataException} instead of a redirect error.
     */
    default boolean isNotFoundRedirect(URI target) {
        return false;
    }

    /** Headers of a data request beyond the usual ones; constants or values from the checked URL only. */
    default Map<String, String> dataHeaders(URI url) {
        return Map.of();
    }

    /** The canonical URL of a stored link, whichever issuer it belongs to; empty if its parts are not valid. */
    static Optional<URI> canonicalUrl(SourceRef ref) {
        return switch (ref.issuer()) {
            case ISHARES -> IsharesExposureSource.urlOf(ref);
            case VANGUARD -> VanguardExposureSource.urlOf(ref);
            case INVESCO -> InvescoExposureSource.urlOf(ref);
            case JUSTETF -> JustEtfExposureSource.urlOf(ref);
        };
    }

    /**
     * The raw path of {@code url} when it is {@code https://{host}/…} exactly: no userinfo, no port (not even an empty
     * one), the host compared lower-cased and in full (so no look-alikes or trailing dot). Null otherwise.
     */
    static String pathOn(URI url, String host) {
        if (url == null || !url.isAbsolute() || url.isOpaque() || !"https".equalsIgnoreCase(url.getScheme())) {
            return null;
        }
        String authority = url.getRawAuthority();
        if (url.getRawUserInfo() != null
                || url.getPort() != -1
                || authority == null
                || !authority.toLowerCase(Locale.ROOT).equals(host)) {
            return null;
        }
        return url.getRawPath();
    }
}
