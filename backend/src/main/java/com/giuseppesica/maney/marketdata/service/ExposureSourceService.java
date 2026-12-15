package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.common.exception.ServiceUnavailableException;
import com.giuseppesica.maney.common.exception.TooManyRequestsException;
import com.giuseppesica.maney.marketdata.dto.ExposureResponse;
import com.giuseppesica.maney.marketdata.dto.ExposureSourceRequest;
import com.giuseppesica.maney.marketdata.model.ExposureIssuer;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Country and sector weights read from the fund issuer's page (docs/exposure-sources.md): link, unlink, "refresh now"
 * and the background refresh of stale links. Unlinked equity and bond funds are read from justETF by their ISIN, with
 * the same cadence, triggers and "refresh now" (docs/exposure-sources.md, "Automatic justETF by ISIN"). Deliberately
 * <b>not</b> transactional: pages are fetched with no transaction open, and each write is a short transaction in
 * {@link ExposureService} that checks the link is still the one fetched (or that there is still none), so a failure
 * record commits on its own and a slow fetch never overwrites a newer link, an unlink or weights typed by hand. With
 * {@code maney.market-data.enabled=false} there are no sources: link and refresh answer 503 and nothing refreshes in
 * the background.
 */
@Service
public class ExposureSourceService {

    /** A link whose last attempt is this old is refreshed when the exposures are next looked at. */
    static final Duration STALE_AFTER = Duration.ofDays(30);

    /** A read that failed, or left a gap justETF could not fill, is tried again after a day. */
    static final Duration RETRY_AFTER = Duration.ofDays(1);
    /** "Refresh now" at most this often per instrument. */
    static final Duration REFRESH_COOLDOWN = Duration.ofMinutes(1);

    private static final Logger log = LoggerFactory.getLogger(ExposureSourceService.class);

    private final ExposureService exposures;
    private final ObjectProvider<ExposureSource> sources;
    private final ObjectProvider<ExposurePageFetcher> fetcher;
    private final MarketDataRefresher refresher;
    private final Clock clock;
    private final Map<Long, Instant> lastManualRefresh = new ConcurrentHashMap<>();
    // True while a background run is queued or running: requests meanwhile are covered by it.
    private final AtomicBoolean staleRunPending = new AtomicBoolean();

    public ExposureSourceService(
            ExposureService exposures,
            ObjectProvider<ExposureSource> sources,
            ObjectProvider<ExposurePageFetcher> fetcher,
            MarketDataRefresher refresher,
            Clock clock) {
        this.exposures = exposures;
        this.sources = sources;
        this.fetcher = fetcher;
        this.refresher = refresher;
        this.clock = clock;
    }

    /**
     * Reads the pasted page and, only if all goes well, links it and replaces the weights; on any failure nothing is
     * saved. 400 {@code EXPOSURE_SOURCE_URL} for a link that is not a supported page, 400
     * {@code EXPOSURE_ISIN_MISMATCH} (with {@code pageIsin}) for another fund's page, 503 {@code EXPOSURE_FETCH} when
     * the page cannot be read, 404 for an unknown instrument.
     */
    public ExposureResponse link(Long instrumentId, String url) {
        List<ExposureSource> available = requireSources();
        SourceRef ref = parse(available, url);
        ExposureService.SourceTarget target = exposures.sourceTarget(instrumentId);
        try {
            FetchedExposure fetched = read(available, ref);
            if (!target.isin().equals(fetched.isin())) {
                throw new BadRequestException(
                        ErrorCode.EXPOSURE_ISIN_MISMATCH,
                        "The page is about ISIN " + fetched.isin() + ", not " + target.isin(),
                        Map.of("pageIsin", fetched.isin()));
            }
            return exposures.linkSource(
                    instrumentId, ref, fetched, fallback(available, target, ref, fetched), clock.instant());
        } catch (ExposureFetchException e) {
            throw unavailable(e);
        }
    }

    /** Unlinks the page; the weights stay. Works with market data off too. */
    public ExposureResponse unlink(Long instrumentId) {
        return exposures.unlinkSource(instrumentId);
    }

    /**
     * Reads the linked page now, or justETF's profile of an unlinked equity or bond fund. 429 within {@link
     * #REFRESH_COOLDOWN} of the previous "refresh now" of the instrument, 409 if it is neither linked nor read by ISIN,
     * 503 {@code EXPOSURE_FETCH} if the page cannot be read (the failure is recorded and the weights stay). justETF not
     * covering the fund is no failure: the weights stay as they are.
     */
    public ExposureResponse refresh(Long instrumentId) {
        List<ExposureSource> available = requireSources();
        ExposureService.SourceTarget target = exposures.sourceTarget(instrumentId);
        if (target.ref() == null && !target.readByIsin()) {
            throw new ConflictException(
                    "The instrument is not linked to a fund page, and only equity and bond funds are read from justETF");
        }
        Instant now = clock.instant();
        AtomicBoolean allowed = new AtomicBoolean();
        Instant last = lastManualRefresh.compute(instrumentId, (id, previous) -> {
            if (previous != null && now.isBefore(previous.plus(REFRESH_COOLDOWN))) {
                return previous;
            }
            allowed.set(true);
            return now;
        });
        if (!allowed.get()) {
            long seconds = Math.max(
                    1, Duration.between(now, last.plus(REFRESH_COOLDOWN)).toSeconds());
            throw new TooManyRequestsException(
                    "The page was read less than a minute ago: try again in " + seconds + " s");
        }
        try {
            Optional<ExposureResponse> saved =
                    target.ref() == null ? fetchByIsin(available, target) : fetchAndSave(available, target);
            return saved.orElseGet(() -> exposures.get(instrumentId));
        } catch (ExposureFetchException e) {
            throw unavailable(e);
        }
    }

    /**
     * When the exposure report or the instrument list is served: queues, on the market-data worker, a refresh of the
     * linked instruments, and of the unlinked equity and bond funds read from justETF, whose last attempt is {@link
     * #STALE_AFTER} old ({@link #RETRY_AFTER} after a failure). Never waits for the network; does nothing while a run
     * is pending or when there are no sources.
     */
    public void refreshStaleInBackground() {
        if (!available() || !staleRunPending.compareAndSet(false, true)) {
            return;
        }
        try {
            Due due = due();
            if (due.isEmpty()) {
                staleRunPending.set(false);
                return;
            }
            refresher.execute(() -> {
                try {
                    refreshStale(due);
                } finally {
                    staleRunPending.set(false);
                }
            });
        } catch (RuntimeException e) {
            staleRunPending.set(false);
            throw e;
        }
    }

    /**
     * The same refresh as {@link #refreshStaleInBackground()}, run now on the caller's thread: for the scheduled run, which
     * already runs on the market-data worker. Returns how many instruments were read (successfully or not).
     */
    public int refreshDue() {
        if (!available()) {
            return 0;
        }
        return refreshStale(due());
    }

    /**
     * After a new equity or bond fund is committed: reads its justETF profile on the market-data worker, unless
     * something read it (or linked it) meanwhile.
     */
    @TransactionalEventListener
    public void onExposureNeeded(InstrumentExposureNeededEvent event) {
        if (!available()) {
            return;
        }
        refresher.execute(() -> {
            try {
                ExposureService.SourceTarget target = exposures.sourceTarget(event.instrumentId());
                if (target.readByIsin() && target.fetchedAt() == null) {
                    fetchByIsin(sources.orderedStream().toList(), target);
                }
            } catch (NotFoundException e) {
                // deleted meanwhile
            } catch (ExposureFetchException e) {
                log.info(
                        "Exposure of new instrument {} not read from justETF: {}",
                        event.instrumentId(),
                        e.getMessage());
            } catch (RuntimeException e) {
                log.warn("Exposure of new instrument {} not read from justETF", event.instrumentId(), e);
            }
        });
    }

    /** What a background run reads: stale links and unlinked funds read by ISIN, and the cutoff it rechecks. */
    private record Due(List<Long> linked, List<Long> byIsin, Instant cutoff) {

        boolean isEmpty() {
            return linked.isEmpty() && byIsin.isEmpty();
        }
    }

    private Due due() {
        Instant now = clock.instant();
        Instant cutoff = now.minus(RETRY_AFTER);
        return new Due(
                exposures.instrumentsWithSourceFetchedBefore(now.minus(STALE_AFTER), cutoff),
                exposures.instrumentsReadByIsinFetchedBefore(now.minus(STALE_AFTER), cutoff),
                cutoff);
    }

    private boolean available() {
        return sources.orderedStream().findAny().isPresent() && fetcher.getIfAvailable() != null;
    }

    private int refreshStale(Due due) {
        List<ExposureSource> available = sources.orderedStream().toList();
        int read = 0;
        for (Long id : due.linked()) {
            read += refreshOne(id, due.cutoff(), false, available);
        }
        for (Long id : due.byIsin()) {
            read += refreshOne(id, due.cutoff(), true, available);
        }
        return read;
    }

    /** Reads one instrument of a background run; 1 if it was read (successfully or not), 0 if it no longer was due. */
    private int refreshOne(Long id, Instant cutoff, boolean byIsin, List<ExposureSource> available) {
        try {
            ExposureService.SourceTarget target = exposures.sourceTarget(id);
            // Linked or unlinked since the run was queued, or refreshed by hand since (a day ago at the latest).
            if ((byIsin ? !target.readByIsin() : target.ref() == null)
                    || (target.fetchedAt() != null && target.fetchedAt().isAfter(cutoff))) {
                return 0;
            }
            if (byIsin) {
                fetchByIsin(available, target);
            } else {
                fetchAndSave(available, target);
            }
            return 1;
        } catch (NotFoundException e) {
            return 0; // deleted meanwhile
        } catch (ExposureFetchException e) {
            log.warn("Exposure of instrument {} not refreshed: {}", id, e.getMessage());
            return 1;
        } catch (RuntimeException e) {
            log.warn("Exposure of instrument {} not refreshed", id, e);
            return 1;
        }
    }

    /**
     * Reads justETF's profile of an unlinked equity or bond fund by its ISIN and saves it; empty when the instrument was
     * linked, deleted or changed asset class meanwhile. justETF not covering the fund (404, or no weights) is no
     * failure. A failure is recorded in the same transaction as the attempt and rethrown.
     */
    private Optional<ExposureResponse> fetchByIsin(
            List<ExposureSource> available, ExposureService.SourceTarget target) {
        FetchedExposure fetched = null;
        String failure = null;
        if (available.stream().noneMatch(s -> s.issuer() == ExposureIssuer.JUSTETF)) {
            failure = "justETF cannot be read";
        } else {
            try {
                FetchedExposure justEtf = read(available, JustEtfExposureSource.refOf(target.isin()));
                if (target.isin().equals(justEtf.isin())) {
                    fetched = justEtf;
                } else {
                    failure = "justETF's page is about ISIN " + justEtf.isin() + ", not " + target.isin();
                }
            } catch (ExposureNoDataException e) {
                // justETF does not cover the fund: nothing to fill, nothing to retry before the usual 30 days.
            } catch (ExposureFetchException e) {
                failure = e.getMessage();
            } catch (RuntimeException e) {
                log.warn("justETF profile of instrument {} not read", target.instrumentId(), e);
                failure = "Unexpected error while reading justETF";
            }
        }
        Optional<ExposureResponse> saved =
                exposures.refreshByIsin(target.instrumentId(), fetched, failure, clock.instant());
        if (failure != null) {
            throw new ExposureFetchException(failure);
        }
        return saved;
    }

    /**
     * Fetches, checks the ISIN and saves; empty when the link changed meanwhile. A failure is recorded in its own
     * transaction (unless the link changed) and rethrown.
     */
    private Optional<ExposureResponse> fetchAndSave(
            List<ExposureSource> available, ExposureService.SourceTarget target) {
        SourceRef ref = target.ref();
        try {
            FetchedExposure fetched = read(available, ref);
            if (!target.isin().equals(fetched.isin())) {
                throw new ExposureFetchException("The page is about ISIN " + fetched.isin() + ", not " + target.isin());
            }
            return exposures.refreshFromSource(
                    target.instrumentId(), ref, fetched, fallback(available, target, ref, fetched), clock.instant());
        } catch (ExposureFetchException e) {
            exposures.recordSourceFailure(target.instrumentId(), ref, e.getMessage(), clock.instant());
            throw e;
        } catch (RuntimeException e) {
            // Recorded too, so an unexpected failure is not retried on every request until the link is 30 days old.
            try {
                exposures.recordSourceFailure(
                        target.instrumentId(), ref, "Unexpected error while reading the page", clock.instant());
            } catch (RuntimeException recordFailure) {
                e.addSuppressed(recordFailure);
            }
            throw e;
        }
    }

    private FetchedExposure read(List<ExposureSource> available, SourceRef ref) {
        ExposurePageFetcher pages = fetcher.getIfAvailable();
        if (pages == null) {
            throw new ServiceUnavailableException("Market data is disabled");
        }
        ExposureSource source = available.stream()
                .filter(s -> s.issuer() == ref.issuer())
                .findFirst()
                .orElseThrow(() -> new ExposureFetchException("Pages of " + label(ref.issuer()) + " cannot be read"));
        ExposurePageFetcher.Page page = pages.fetchPage(source, ref);
        List<String> data = new ArrayList<>();
        for (URI url : source.dataUrls(page.body(), ref)) {
            try {
                data.add(pages.fetchData(source, url, page.cookies()));
            } catch (ExposureFetchException e) {
                // Kept in its dimension: a bond fund still gets its countries when its sector request fails.
                data.add(null);
            }
        }
        return source.read(page.body(), data, ref);
    }

    /**
     * justETF's weights for what {@code fetched} leaves empty (docs/exposure-sources.md, "Gaps"), or null when nothing
     * is missing, justETF is not available, or it cannot be read: it only fills, so its failures never fail the read.
     */
    private ExposureService.Fallback fallback(
            List<ExposureSource> available,
            ExposureService.SourceTarget target,
            SourceRef ref,
            FetchedExposure fetched) {
        if (!target.needsFallback(ref, fetched)
                || available.stream().noneMatch(s -> s.issuer() == ExposureIssuer.JUSTETF)) {
            return ExposureService.Fallback.NONE;
        }
        try {
            FetchedExposure justEtf = read(available, JustEtfExposureSource.refOf(target.isin()));
            return target.isin().equals(justEtf.isin())
                    ? new ExposureService.Fallback(justEtf, null)
                    : new ExposureService.Fallback(null, "its page is about ISIN " + justEtf.isin());
        } catch (ExposureNoDataException e) {
            // justETF does not cover the fund: nothing to fill, nothing to retry.
            return ExposureService.Fallback.NONE;
        } catch (ExposureFetchException e) {
            log.info("justETF did not fill the gaps of instrument {}: {}", target.instrumentId(), e.getMessage());
            return new ExposureService.Fallback(null, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("justETF did not fill the gaps of instrument {}", target.instrumentId(), e);
            return new ExposureService.Fallback(null, "unexpected error");
        }
    }

    /** The union of the sources' rules: the first source that accepts the URL. */
    static SourceRef parse(List<ExposureSource> available, String url) {
        String text = url == null ? "" : url.trim();
        if (!text.isEmpty() && text.length() <= ExposureSourceRequest.MAX_URL_LENGTH) {
            try {
                URI uri = new URI(text);
                for (ExposureSource source : available) {
                    Optional<SourceRef> ref = source.parse(uri);
                    if (ref.isPresent()) {
                        return ref.get();
                    }
                }
            } catch (URISyntaxException e) {
                // not a URL: same answer as an unsupported one
            }
        }
        throw new BadRequestException(
                ErrorCode.EXPOSURE_SOURCE_URL,
                "Paste the fund's English product page on www.ishares.com (…/en/products/…), www.vanguard.co.uk,"
                        + " www.invesco.com (…/en/financial-products/etfs/….html), or its justETF profile"
                        + " (www.justetf.com/…/etf-profile.html?isin=…)");
    }

    private List<ExposureSource> requireSources() {
        List<ExposureSource> available = sources.orderedStream().toList();
        if (available.isEmpty() || fetcher.getIfAvailable() == null) {
            throw new ServiceUnavailableException("Market data is disabled");
        }
        return available;
    }

    private static ServiceUnavailableException unavailable(ExposureFetchException e) {
        return new ServiceUnavailableException(ErrorCode.EXPOSURE_FETCH, e.getMessage());
    }

    private static String label(ExposureIssuer issuer) {
        return switch (issuer) {
            case ISHARES -> "iShares";
            case VANGUARD -> "Vanguard";
            case INVESCO -> "Invesco";
            case JUSTETF -> "justETF";
        };
    }
}
