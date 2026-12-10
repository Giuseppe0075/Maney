package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ServiceUnavailableException;
import com.giuseppesica.maney.config.ManeyProperties;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Write side of market data: fetches quotes, price history and FX rates from the providers and stores them.
 * Deliberately <b>not</b> transactional: providers are called with no transaction open, and each store step is its own
 * short transaction in {@link MarketDataStore}. With {@code maney.market-data.enabled=false} there are no providers:
 * the jobs do nothing and the request paths answer 503.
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

    /** Refreshes the quote of every instrument with a symbol. Symbols that fail are skipped. Returns how many. */
    public int refreshAllQuotes() {
        PriceProvider provider = priceProvider.getIfAvailable();
        Map<Long, String> symbols = store.symbols();
        if (provider == null || symbols.isEmpty()) {
            return 0;
        }
        Map<String, Quote> quotes = provider.latest(new HashSet<>(symbols.values()));
        Map<Long, Quote> byInstrument = new LinkedHashMap<>();
        symbols.forEach((id, symbol) -> {
            Quote quote = quotes.get(symbol);
            if (quote != null) {
                byInstrument.put(id, quote);
            }
        });
        store.saveQuotes(byInstrument, provider.name(), clock.instant(), calendar.zone());
        log.debug("Refreshed {} of {} quotes", byInstrument.size(), symbols.size());
        return byInstrument.size();
    }

    /** Fetches one instrument's quote now: 404/400 as {@link MarketDataStore#symbol}, 503 if no quote comes back. */
    public void refreshQuote(Long instrumentId) {
        String symbol = store.symbol(instrumentId);
        PriceProvider provider = requirePriceProvider();
        Quote quote = provider.latest(List.of(symbol)).get(symbol);
        if (quote == null) {
            throw new ServiceUnavailableException("The price provider returned no quote for " + symbol);
        }
        store.saveQuotes(Map.of(instrumentId, quote), provider.name(), clock.instant(), calendar.zone());
    }

    /**
     * Loads daily closes from {@code maney.market-data.history-from}. Returns how many.
     *
     * @throws MarketDataUnavailableException if the provider fails
     */
    public int backfillHistory(Long instrumentId) {
        String symbol = store.symbol(instrumentId);
        List<DailyClose> closes = requirePriceProvider().history(symbol, historyFrom);
        store.saveHistory(instrumentId, closes);
        log.info("Loaded {} daily prices of {}", closes.size(), symbol);
        return closes.size();
    }

    /** Instruments with a symbol whose history backfill never succeeded. */
    public List<Long> instrumentsWithoutPriceHistory() {
        return store.instrumentsWithoutPriceHistory();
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
