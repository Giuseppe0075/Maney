package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.config.ManeyProperties;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Background refreshes (see docs/phase-3-investments.md, "Jobs"). Failures are logged and retried at the next run;
 * they never propagate. Off when {@code maney.market-data.enabled=false}.
 */
@Component
@ConditionalOnBooleanProperty(name = "maney.market-data.enabled", matchIfMissing = true)
public class MarketDataJobs {

    private static final Logger log = LoggerFactory.getLogger(MarketDataJobs.class);

    private final MarketDataService marketData;
    private final MarketCalendar calendar;
    private final Clock clock;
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

    /** At startup: FX rates if missing or stale, and the price history of instruments whose backfill never ran. */
    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        if (marketData.fxRatesStale()) {
            refreshFxRates();
        }
        for (Long instrumentId : marketData.instrumentsWithoutPriceHistory()) {
            backfill(instrumentId);
        }
    }

    /** After the instrument is committed, off the request thread: quote first (visible sooner), then history. */
    @Async
    @TransactionalEventListener
    public void onSymbolChanged(InstrumentSymbolChangedEvent event) {
        try {
            marketData.refreshQuote(event.instrumentId());
        } catch (RuntimeException e) {
            log.warn("Quote of instrument {} not loaded: {}", event.instrumentId(), e.getMessage());
        }
        backfill(event.instrumentId());
    }

    private void backfill(Long instrumentId) {
        try {
            marketData.backfillHistory(instrumentId);
        } catch (RuntimeException e) {
            log.warn("Price history of instrument {} not loaded: {}", instrumentId, e.getMessage());
        }
    }
}
