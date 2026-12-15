package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.config.ManeyProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

/**
 * Every hour while the markets are open on trading days ({@code maney.market-data.refresh-cron} in
 * {@code market-zone}, 08:30 to 22:30 Europe/Rome on weekdays by default), so prices stay current and every day has its
 * close even when nobody opens the app: the instruments still to resolve by ISIN (docs/shared-instruments.md), all
 * quotes (each stored as that day's close so far; the 22:30 run, after the
 * close, leaves the final one), FX rates if stale, pending price histories, the deletion of intraday quotes older than
 * {@link MarketDataStore#INTRADAY_RETENTION}, then the fund breakdowns that are due (docs/exposure-sources.md). Each step's failure is logged and does not stop the next. If the server was off at the
 * last scheduled moment, or an instrument is still to resolve or has no price history yet, the run happens once at
 * startup too; with the job off ({@code -}), pending instruments are still resolved and their histories loaded once
 * at startup.
 *
 * <p>The scheduler only hands the run to {@link MarketDataRefresher}'s single worker thread, so it never runs
 * concurrently with an on-demand refresh and never holds the scheduler thread on the network. Scheduling is enabled
 * only with market data on ({@link ScheduledRefreshConfig}); with {@code maney.market-data.enabled=false} this does nothing
 * either way.
 */
@Component
public class ScheduledRefreshJob {

    private static final Logger log = LoggerFactory.getLogger(ScheduledRefreshJob.class);

    private final MarketDataRefresher refresher;
    private final MarketDataService marketData;
    private final MarketDataStore store;
    private final ExposureSourceService exposureSources;
    private final InstrumentResolutionService resolution;
    private final MarketCalendar calendar;
    private final String cronExpression;
    private final CronExpression cron;
    private final boolean enabled;
    private final Clock clock;
    // True while a run is queued but not started: a second trigger meanwhile is covered by it.
    private final AtomicBoolean queued = new AtomicBoolean();

    public ScheduledRefreshJob(
            MarketDataRefresher refresher,
            MarketDataService marketData,
            MarketDataStore store,
            ExposureSourceService exposureSources,
            InstrumentResolutionService resolution,
            ManeyProperties properties,
            Clock clock) {
        this.refresher = refresher;
        this.marketData = marketData;
        this.store = store;
        this.exposureSources = exposureSources;
        this.resolution = resolution;
        this.calendar = MarketCalendar.of(properties.marketData());
        String expression = properties.marketData().refreshCron();
        // Parsed here, so a bad expression fails the startup.
        this.cronExpression = Scheduled.CRON_DISABLED.equals(expression) ? null : expression;
        this.cron = cronExpression == null ? null : CronExpression.parse(cronExpression);
        this.enabled = properties.marketData().enabled();
        this.clock = clock;
    }

    /** The cron expression, null when {@code -} turned the job off. */
    String cronExpression() {
        return cronExpression;
    }

    ZoneId zone() {
        return calendar.zone();
    }

    /** By the scheduler: queues the run on the market-data worker and returns at once; nothing on a non-trading day. */
    public void runScheduled() {
        if (!enabled) {
            return;
        }
        if (!calendar.isTradingDay(calendar.today(clock))) {
            log.info("Scheduled refresh skipped: {} is not a trading day", calendar.today(clock));
            return;
        }
        queue("scheduled");
    }

    /**
     * At startup: runs once if the last scheduled moment passed with no quote fetched since (the server was off), or if
     * an instrument is still to resolve or has no price history yet. With {@code -} (the job off) only the pending
     * instruments are resolved and their histories loaded, so nothing stays pending for good.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void catchUpAtStartup() {
        if (!enabled) {
            return;
        }
        try {
            if (cron == null) {
                if (resolution.hasPending()
                        || !marketData.instrumentsNeedingHistory().isEmpty()) {
                    refresher.execute(this::resolveAndLoadPending);
                }
            } else if (catchUpDue(cron, calendar, store.newestQuoteFetch().orElse(null), clock)) {
                queue("catch-up at startup");
            } else if (resolution.hasPending()
                    || !marketData.instrumentsNeedingHistory().isEmpty()) {
                queue("instruments pending at startup");
            }
        } catch (RuntimeException e) {
            log.warn("Scheduled refresh catch-up not checked: {}", e.getMessage());
        }
    }

    /**
     * Whether the most recent scheduled moment of {@code cron} (in the calendar's zone) on a trading day that is already
     * past has no quote fetched at or after it. False when there is no such moment in the last 14 days.
     */
    static boolean catchUpDue(CronExpression cron, MarketCalendar calendar, Instant newestFetch, Clock clock) {
        Optional<Instant> moment = lastScheduledMoment(cron, calendar, clock);
        return moment.isPresent() && (newestFetch == null || newestFetch.isBefore(moment.get()));
    }

    /** The latest moment of {@code cron} at or before now that falls on a trading day, within the last 14 days. */
    static Optional<Instant> lastScheduledMoment(CronExpression cron, MarketCalendar calendar, Clock clock) {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(calendar.zone()));
        ZonedDateTime candidate = now.minusDays(14);
        ZonedDateTime last = null;
        // Bounded, in case of a cron that fires every second.
        for (int i = 0; i < 100_000; i++) {
            ZonedDateTime next = cron.next(candidate);
            if (next == null || next.isAfter(now)) {
                break;
            }
            if (calendar.isTradingDay(next.toLocalDate())) {
                last = next;
            }
            candidate = next;
        }
        return Optional.ofNullable(last).map(ZonedDateTime::toInstant);
    }

    private void queue(String trigger) {
        if (queued.compareAndSet(false, true)) {
            try {
                refresher.execute(() -> {
                    queued.set(false);
                    run(trigger);
                });
            } catch (RuntimeException e) {
                queued.set(false);
                throw e;
            }
        }
    }

    /** On the market-data worker, with the job off: resolves the pending instruments and loads missing histories. */
    void resolveAndLoadPending() {
        try {
            int resolved = resolution.resolvePending();
            int loaded = marketData.backfillPendingHistory();
            log.info("Startup: {} instruments resolved, {} price histories loaded", resolved, loaded);
        } catch (RuntimeException e) {
            log.warn("Startup: pending instruments not resolved or loaded", e);
        }
    }

    /** On the market-data worker: every step, each failure logged and not stopping the next; one INFO line. */
    void run(String trigger) {
        List<String> done = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        try {
            done.add(resolution.resolvePending() + " instruments resolved");
        } catch (RuntimeException e) {
            log.warn("Scheduled refresh: instruments not resolved", e);
            failed.add("instruments (" + e.getMessage() + ")");
        }
        try {
            done.add(marketData.refreshAllQuotes() + " quotes stored");
        } catch (RuntimeException e) {
            log.warn("Scheduled refresh: quotes not refreshed", e);
            failed.add("quotes (" + e.getMessage() + ")");
        }
        try {
            if (marketData.fxRatesStale()) {
                done.add(marketData.refreshFxRates() + " FX rates stored");
            } else {
                done.add("FX rates up to date");
            }
        } catch (RuntimeException e) {
            log.warn("Scheduled refresh: FX rates not refreshed", e);
            failed.add("FX rates (" + e.getMessage() + ")");
        }
        try {
            done.add(marketData.backfillPendingHistory() + " price histories loaded");
        } catch (RuntimeException e) {
            log.warn("Scheduled refresh: price histories not loaded", e);
            failed.add("price histories (" + e.getMessage() + ")");
        }
        try {
            done.add(store.deleteOldIntradayQuotes(clock.instant()) + " old intraday quotes deleted");
        } catch (RuntimeException e) {
            log.warn("Scheduled refresh: old intraday quotes not deleted", e);
            failed.add("intraday quotes (" + e.getMessage() + ")");
        }
        try {
            done.add(exposureSources.refreshDue() + " fund breakdowns read");
        } catch (RuntimeException e) {
            log.warn("Scheduled refresh: fund breakdowns not refreshed", e);
            failed.add("fund breakdowns (" + e.getMessage() + ")");
        }
        log.info(
                "Scheduled refresh ({}): {}{}",
                trigger,
                String.join(", ", done),
                failed.isEmpty() ? "" : "; failed: " + String.join(", ", failed));
    }
}
