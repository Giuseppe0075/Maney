package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ServiceUnavailableException;
import com.giuseppesica.maney.config.ManeyProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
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
 * short transaction in {@link MarketDataStore}. Prices are stored only if the instrument still has the symbol they were
 * fetched for. With {@code maney.market-data.enabled=false} there are no providers: the jobs do nothing and the request
 * paths answer 503.
 */
@Service
public class MarketDataService {

    private static final Logger log = LoggerFactory.getLogger(MarketDataService.class);
    private static final int MAX_QUERY_LENGTH = 100;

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
     * Refreshes the quote of every instrument with a symbol. Symbols that fail are skipped, and each instrument is saved
     * in its own transaction, so one failure (e.g. an instrument deleted meanwhile) does not lose the others. Returns
     * how many quotes were stored.
     */
    public int refreshAllQuotes() {
        PriceProvider provider = priceProvider.getIfAvailable();
        Map<Long, String> symbols = store.symbols();
        if (provider == null || symbols.isEmpty()) {
            return 0;
        }
        Map<String, Quote> quotes = provider.latest(new HashSet<>(symbols.values()));
        Instant fetchedAt = clock.instant();
        int saved = 0;
        for (Map.Entry<Long, String> entry : symbols.entrySet()) {
            Quote quote = quotes.get(entry.getValue());
            if (quote == null) {
                continue;
            }
            try {
                if (store.saveQuote(
                        entry.getKey(), entry.getValue(), quote, provider.name(), fetchedAt, calendar.zone())) {
                    saved++;
                }
            } catch (DataAccessException e) {
                log.warn(
                        "Quote of instrument {} not saved: {}",
                        entry.getKey(),
                        e.getMostSpecificCause().getMessage());
            }
        }
        log.debug("Refreshed {} of {} quotes", saved, symbols.size());
        return saved;
    }

    /** Fetches one instrument's quote now: 404/400 as {@link MarketDataStore#symbol}, 503 if no quote comes back. */
    public void refreshQuote(Long instrumentId) {
        String symbol = store.symbol(instrumentId);
        PriceProvider provider = requirePriceProvider();
        Quote quote = provider.latest(List.of(symbol)).get(symbol);
        if (quote == null) {
            throw new ServiceUnavailableException("The price provider returned no quote for " + symbol);
        }
        store.saveQuote(instrumentId, symbol, quote, provider.name(), clock.instant(), calendar.zone());
    }

    /**
     * Loads daily closes from {@code maney.market-data.history-from} and marks the history loaded, one instrument at a
     * time across all callers. Returns how many closes were stored (0 if the symbol changed meanwhile).
     *
     * @throws MarketDataUnavailableException if the provider fails; the instrument stays pending and is retried
     */
    public int backfillHistory(Long instrumentId) {
        synchronized (historyLock) {
            String symbol = store.symbol(instrumentId);
            List<DailyClose> closes = requirePriceProvider().history(symbol, historyFrom);
            if (!store.saveHistory(instrumentId, symbol, closes, clock.instant())) {
                log.info("Instrument {} no longer has symbol {}: its history was discarded", instrumentId, symbol);
                return 0;
            }
            log.info("Loaded {} daily prices of {}", closes.size(), symbol);
            return closes.size();
        }
    }

    /**
     * Backfills, one after the other, every instrument whose history is still to load. Failures are logged and stay
     * pending for the next run. Returns how many instruments were attempted successfully.
     */
    public int backfillPendingHistory() {
        if (priceProvider.getIfAvailable() == null) {
            return 0;
        }
        int loaded = 0;
        for (Long instrumentId : store.instrumentsNeedingHistory()) {
            try {
                backfillHistory(instrumentId);
                loaded++;
            } catch (RuntimeException e) {
                log.warn("Price history of instrument {} not loaded: {}", instrumentId, e.getMessage());
            }
        }
        return loaded;
    }

    /** Instruments with a symbol whose price history is still to load. */
    public List<Long> instrumentsNeedingHistory() {
        return store.instrumentsNeedingHistory();
    }

    /** Listings for an ISIN or a name; 503 if the provider is unreachable or market data is off. */
    public List<InstrumentCandidate> lookup(String query) {
        String q = query.trim();
        if (q.isEmpty() || q.length() > MAX_QUERY_LENGTH) {
            throw new BadRequestException("The search must have 1 to " + MAX_QUERY_LENGTH + " characters");
        }
        try {
            return requirePriceProvider().search(q);
        } catch (MarketDataUnavailableException e) {
            log.warn("Instrument lookup failed: {}", e.getMessage());
            throw new ServiceUnavailableException("The price provider is unreachable, try again later");
        }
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
