package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.config.ManeyProperties;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Live prices refresh on demand: there is no polling. Serving the holdings or the instrument list calls
 * {@link #refreshIfStale()}, which starts one background refresh when the newest quote is older than
 * {@code refresh-interval} (hourly outside market hours), so live prices move only while someone has the app open. The
 * refresh loads all quotes, then the FX rates if stale, then retries pending price histories (at most hourly). Besides
 * that, {@link ScheduledRefreshJob} runs every hour of market hours on weekdays (08:30 to 22:30 Europe/Rome by default,
 * plus a catch-up at startup when the server was off), so prices and every trading day's close stay current even when
 * nobody opens the app.
 *
 * <p>Everything runs on one dedicated thread: never on a request thread, never concurrently with itself, and history
 * backfills (also queued after an instrument is created) strictly one at a time. The scheduled run and the reads of fund
 * pages ({@link #execute}) use the same thread. With {@code maney.market-data.enabled=false} nothing is ever started.
 */
@Component
public class MarketDataRefresher {

    static final Duration RETRY_INTERVAL = Duration.ofHours(1);
    private static final Logger log = LoggerFactory.getLogger(MarketDataRefresher.class);

    private final MarketDataService marketData;
    private final MarketDataStore store;
    private final MarketCalendar calendar;
    private final Duration refreshInterval;
    private final boolean enabled;
    private final Clock clock;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("market-data-refresh").daemon().factory());
    private final AtomicBoolean refreshing = new AtomicBoolean();
    // True while a quote or backfill run is queued but not started: requests meanwhile are covered by that run.
    private final AtomicBoolean quotesQueued = new AtomicBoolean();
    private final AtomicBoolean backfillQueued = new AtomicBoolean();
    // When the last refresh started, so a provider that returns nothing is not asked again on every request.
    private volatile Instant lastRefresh;
    private volatile Instant lastFxAttempt;
    private volatile Instant lastBackfillRetry;

    public MarketDataRefresher(
            MarketDataService marketData, MarketDataStore store, ManeyProperties properties, Clock clock) {
        this.marketData = marketData;
        this.store = store;
        this.calendar = MarketCalendar.of(properties.marketData());
        this.refreshInterval = properties.marketData().refreshInterval();
        this.enabled = properties.marketData().enabled();
        this.clock = clock;
    }

    /**
     * Starts a background refresh if quotes are stale and none is running. Never waits for the network. Returns whether
     * a refresh is in flight after the call.
     */
    public boolean refreshIfStale() {
        if (!enabled) {
            return false;
        }
        Instant newest = latest(store.newestQuoteFetch().orElse(null), lastRefresh);
        boolean due = calendar.isQuoteRefreshDue(newest, refreshInterval, clock)
                || (marketData.priceProviderCatchingUp()
                        && (lastRefresh == null || !clock.instant().isBefore(lastRefresh.plus(refreshInterval))));
        if (due && refreshing.compareAndSet(false, true)) {
            lastRefresh = clock.instant();
            try {
                worker.execute(this::refresh);
            } catch (RuntimeException e) {
                refreshing.set(false);
                throw e;
            }
        }
        return refreshing.get();
    }

    /** True while a refresh started by {@link #refreshIfStale()} is running or queued. */
    public boolean isRefreshing() {
        return refreshing.get();
    }

    /**
     * After the instrument is committed, off the request thread: quotes first (visible sooner), then history. An import
     * creating many instruments queues one quote refresh (of all instruments) and one backfill run, not one per
     * instrument.
     */
    @TransactionalEventListener
    public void onPricesNeeded(InstrumentPricesNeededEvent event) {
        if (!enabled) {
            return;
        }
        if (quotesQueued.compareAndSet(false, true)) {
            worker.execute(() -> {
                quotesQueued.set(false);
                try {
                    marketData.refreshAllQuotes();
                } catch (RuntimeException e) {
                    log.warn("Quotes of new instruments not loaded: {}", e.getMessage());
                }
            });
        }
        requestBackfill();
    }

    /**
     * Runs another outbound market-data job (reading issuer pages, docs/exposure-sources.md) on the same worker thread,
     * after whatever is queued, so it never runs concurrently with a price refresh.
     */
    public void execute(Runnable job) {
        worker.execute(job);
    }

    private void refresh() {
        try {
            marketData.refreshAllQuotes();
            Instant now = clock.instant();
            if (isDue(lastFxAttempt, now) && marketData.fxRatesStale()) {
                lastFxAttempt = now;
                marketData.refreshFxRates();
            }
            if (isDue(lastBackfillRetry, now)) {
                lastBackfillRetry = now;
                marketData.backfillPendingHistory();
            }
        } catch (RuntimeException e) {
            log.warn("Market data refresh failed: {}", e.getMessage());
        } finally {
            refreshing.set(false);
        }
    }

    /** Queues one run over all pending histories, unless one is already queued. */
    private void requestBackfill() {
        if (backfillQueued.compareAndSet(false, true)) {
            worker.execute(() -> {
                backfillQueued.set(false);
                try {
                    marketData.backfillPendingHistory();
                } catch (RuntimeException e) {
                    log.warn("Price history backfill failed: {}", e.getMessage());
                }
            });
        }
    }

    private static boolean isDue(Instant lastAttempt, Instant now) {
        return lastAttempt == null || !now.isBefore(lastAttempt.plus(RETRY_INTERVAL));
    }

    private static Instant latest(Instant a, Instant b) {
        return a == null ? b : b == null || a.isAfter(b) ? a : b;
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
    }
}
