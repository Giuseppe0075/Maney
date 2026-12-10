package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.config.ManeyProperties;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Background refreshes (see docs/phase-3-investments.md, "Jobs"). Failures are logged and retried at the next run;
 * they never propagate. Off when {@code maney.market-data.enabled=false}.
 *
 * <p>Work triggered by events (new symbols, startup, the hourly backfill retry) runs on one dedicated thread, so history
 * backfills never run concurrently and never on a request thread. Quote and FX schedules run on Spring's scheduler.
 */
@Component
@ConditionalOnBooleanProperty(name = "maney.market-data.enabled", matchIfMissing = true)
public class MarketDataJobs {

    private static final Logger log = LoggerFactory.getLogger(MarketDataJobs.class);

    private final MarketDataService marketData;
    private final MarketCalendar calendar;
    private final Clock clock;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("market-data-worker").daemon().factory());
    // True while a backfill run is queued but not started: requests meanwhile are covered by that run.
    private final AtomicBoolean backfillQueued = new AtomicBoolean();
    private volatile Instant lastQuoteRefresh;

    public MarketDataJobs(MarketDataService marketData, ManeyProperties properties, Clock clock) {
        this.marketData = marketData;
        this.calendar = MarketCalendar.of(properties.marketData());
        this.clock = clock;
    }

    /** Runs every refresh interval from startup; fetches only when {@link MarketCalendar#isQuoteRefreshDue} says so. */
    @Scheduled(fixedDelayString = "${maney.market-data.refresh-interval:60s}")
    public void refreshQuotes() {
        if (!calendar.isQuoteRefreshDue(lastQuoteRefresh, clock)) {
            return;
        }
        lastQuoteRefresh = clock.instant();
        try {
            marketData.refreshAllQuotes();
        } catch (RuntimeException e) {
            log.warn("Quote refresh failed: {}", e.getMessage());
        }
    }

    @Scheduled(cron = "0 30 16 * * MON-FRI", zone = "Europe/Rome")
    public void refreshFxRates() {
        try {
            marketData.refreshFxRates();
        } catch (RuntimeException e) {
            log.warn("FX rate refresh failed: {}", e.getMessage());
        }
    }

    /** Retries the price history of instruments whose backfill has not succeeded yet. */
    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1H")
    public void retryHistoryBackfills() {
        requestBackfill();
    }

    /** At startup: FX rates if missing or stale, then the pending price histories. */
    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        worker.execute(() -> {
            try {
                if (marketData.fxRatesStale()) {
                    marketData.refreshFxRates();
                }
            } catch (RuntimeException e) {
                log.warn("FX rate refresh failed: {}", e.getMessage());
            }
        });
        requestBackfill();
    }

    /** After the instrument is committed, off the request thread: quote first (visible sooner), then history. */
    @TransactionalEventListener
    public void onSymbolChanged(InstrumentSymbolChangedEvent event) {
        worker.execute(() -> {
            try {
                marketData.refreshQuote(event.instrumentId());
            } catch (RuntimeException e) {
                log.warn("Quote of instrument {} not loaded: {}", event.instrumentId(), e.getMessage());
            }
        });
        requestBackfill();
    }

    /** Queues one run over all pending instruments, unless one is already queued. */
    void requestBackfill() {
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

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
    }
}
