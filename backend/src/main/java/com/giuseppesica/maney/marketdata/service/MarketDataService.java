package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.ServiceUnavailableException;
import com.giuseppesica.maney.config.ManeyProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * Write side of market data: fetches quotes, price history and FX rates from the providers and stores them.
 * Deliberately <b>not</b> transactional: providers are called with no transaction open, and each store step is its own
 * short transaction in {@link MarketDataStore}. Prices are stored only if the instrument still has the key (symbol or
 * ISIN) they were fetched for. With {@code maney.market-data.enabled=false} there are no providers: the refreshes do
 * nothing.
 */
@Service
public class MarketDataService {

    private static final Logger log = LoggerFactory.getLogger(MarketDataService.class);

    private final MarketDataStore store;
    private final ObjectProvider<PriceProvider> priceProvider;
    private final ObjectProvider<FxRateProvider> fxRateProvider;
    private final MarketCalendar calendar;
    private final LocalDate historyFrom;
    private final Clock clock;
    // History requests run one at a time: providers rate-limit, and an import creates many instruments at once.
    private final Object historyLock = new Object();

    public MarketDataService(
            MarketDataStore store,
            ObjectProvider<PriceProvider> priceProvider,
            ObjectProvider<FxRateProvider> fxRateProvider,
            ManeyProperties properties,
            Clock clock) {
        this.store = store;
        this.priceProvider = priceProvider;
        this.fxRateProvider = fxRateProvider;
        this.calendar = MarketCalendar.of(properties.marketData());
        this.historyFrom = properties.marketData().historyFrom();
        this.clock = clock;
    }

    /**
     * Refreshes the quote of every instrument the provider can price. Keys that fail are skipped, and each instrument is
     * saved in its own transaction, so one failure (e.g. an instrument deleted meanwhile) does not lose the others.
     * Returns how many quotes were stored.
     */
    public int refreshAllQuotes() {
        PriceProvider provider = priceProvider.getIfAvailable();
        if (provider == null) {
            return 0;
        }
        Map<Long, PriceTarget> targets = store.targets(provider.key());
        if (targets.isEmpty()) {
            return 0;
        }
        Map<String, Quote> quotes = provider.latest(targets.values());
        Instant fetchedAt = clock.instant();
        int saved = 0;
        for (Map.Entry<Long, PriceTarget> entry : targets.entrySet()) {
            Quote quote = quotes.get(entry.getValue().key());
            if (quote == null) {
                continue;
            }
            try {
                if (store.saveQuote(
                        entry.getKey(),
                        provider.key(),
                        entry.getValue().key(),
                        quote,
                        provider.name(),
                        fetchedAt,
                        calendar.zone())) {
                    saved++;
                }
            } catch (DataAccessException e) {
                log.warn(
                        "Quote of instrument {} not saved: {}",
                        entry.getKey(),
                        e.getMostSpecificCause().getMessage());
            }
        }
        log.debug("Refreshed {} of {} quotes", saved, targets.size());
        return saved;
    }

    /**
     * Loads daily closes from {@code maney.market-data.history-from} and marks the history loaded, one instrument at a
     * time across all callers. Does nothing for providers without history. Returns how many closes were stored (for
     * justETF's history, only those on days that had none; 0 if the key changed meanwhile).
     *
     * @throws MarketDataUnavailableException if the provider fails; the instrument stays pending and is retried
     */
    public int backfillHistory(Long instrumentId) {
        PriceProvider provider = requirePriceProvider();
        if (!provider.providesHistory()) {
            return 0;
        }
        return loadHistory(instrumentId, provider).size();
    }

    /** The days that got a close, oldest first; 404 as {@link MarketDataStore#target}. */
    private List<LocalDate> loadHistory(Long instrumentId, PriceProvider provider) {
        synchronized (historyLock) {
            String key = store.target(instrumentId, provider.key()).key();
            List<DailyClose> closes = provider.history(key, historyFrom);
            Optional<List<LocalDate>> stored = store.saveHistory(
                    instrumentId, provider.key(), key, closes, provider.historySource(), clock.instant());
            if (stored.isEmpty()) {
                log.info("Instrument {} no longer has key {}: its history was discarded", instrumentId, key);
                return List.of();
            }
            log.info("Loaded {} daily prices of {} ({} received)", stored.get().size(), key, closes.size());
            return stored.get();
        }
    }

    /**
     * Backfills, one after the other, every instrument whose history is still to load. Failures are logged and stay
     * pending for the next run. Returns how many instruments were loaded.
     */
    public int backfillPendingHistory() {
        PriceProvider provider = priceProvider.getIfAvailable();
        if (provider == null || !provider.providesHistory()) {
            return 0;
        }
        int loaded = 0;
        for (Long instrumentId : store.instrumentsNeedingHistory(provider.key())) {
            try {
                backfillHistory(instrumentId);
                loaded++;
            } catch (RuntimeException e) {
                log.warn("Price history of instrument {} not loaded: {}", instrumentId, e.getMessage());
            }
        }
        return loaded;
    }

    /** Whether the price provider has a catch-up to continue on the next refresh. */
    public boolean priceProviderCatchingUp() {
        PriceProvider provider = priceProvider.getIfAvailable();
        return provider != null && provider.catchingUp();
    }

    /** Instruments whose price history is still to load (empty for providers without history). */
    public List<Long> instrumentsNeedingHistory() {
        PriceProvider provider = priceProvider.getIfAvailable();
        if (provider == null || !provider.providesHistory()) {
            return List.of();
        }
        return store.instrumentsNeedingHistory(provider.key());
    }

    /** Whether FX rates are missing or older than the last ECB publication. */
    public boolean fxRatesStale() {
        Optional<LocalDate> latest = store.latestFxDate();
        return latest.isEmpty() || latest.get().isBefore(calendar.expectedFxDate(clock));
    }

    /**
     * Loads the ECB rates published after the latest stored day, or since {@code history-from} when there are none
     * (the provider picks the daily, 90-day or full feed accordingly). Returns how many rates were stored.
     *
     * @throws MarketDataUnavailableException if the ECB cannot be reached
     */
    public int refreshFxRates() {
        FxRateProvider provider = fxRateProvider.getIfAvailable();
        if (provider == null) {
            return 0;
        }
        LocalDate from = store.latestFxDate().map(d -> d.plusDays(1)).orElse(historyFrom);
        if (from.isAfter(calendar.today(clock))) {
            return 0;
        }
        List<ReferenceRate> rates = provider.rates(from);
        store.saveFxRates(rates);
        log.info("Loaded {} FX rates since {}", rates.size(), from);
        return rates.size();
    }

    private PriceProvider requirePriceProvider() {
        PriceProvider provider = priceProvider.getIfAvailable();
        if (provider == null) {
            throw new ServiceUnavailableException("Market data is disabled");
        }
        return provider;
    }
}
