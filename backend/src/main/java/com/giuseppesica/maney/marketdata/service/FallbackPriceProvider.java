package com.giuseppesica.maney.marketdata.service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A primary price provider backed up by another with the same key: latest quotes come from the primary, and the
 * fallback is asked, once per call, for every target the primary did not answer (unknown, failed, or the primary
 * failing altogether). When both answer nothing for a target it simply has no quote. History, search and the catch-up
 * state belong to the fallback. Used as Google Finance first, Deutsche Börse second.
 */
public class FallbackPriceProvider implements PriceProvider {

    private static final Logger log = LoggerFactory.getLogger(FallbackPriceProvider.class);

    private final String name;
    private final PriceProvider primary;
    private final PriceProvider fallback;
    // Whether the last latest() call asked the fallback: its catch-up state only matters if it is still being asked.
    private volatile boolean fallbackAsked;

    public FallbackPriceProvider(String name, PriceProvider primary, PriceProvider fallback) {
        if (primary.key() != fallback.key()) {
            throw new IllegalStateException("Both providers must use the same key");
        }
        this.name = name;
        this.primary = primary;
        this.fallback = fallback;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public PriceKey key() {
        return primary.key();
    }

    @Override
    public Map<String, Quote> latest(Collection<PriceTarget> targets) {
        Map<String, PriceTarget> wanted = new LinkedHashMap<>();
        targets.forEach(t -> wanted.putIfAbsent(t.key(), t));
        Map<String, Quote> quotes = new LinkedHashMap<>();
        if (wanted.isEmpty()) {
            return quotes;
        }
        try {
            primary.latest(List.copyOf(wanted.values())).forEach((key, quote) -> {
                if (quote != null && wanted.containsKey(key)) {
                    quotes.put(key, quote);
                }
            });
        } catch (RuntimeException e) {
            log.warn("{} failed, asking {} for every price: {}", primary.name(), fallback.name(), e.getMessage());
        }
        List<PriceTarget> rest = wanted.values().stream()
                .filter(t -> !quotes.containsKey(t.key()))
                .toList();
        fallbackAsked = !rest.isEmpty();
        if (fallbackAsked) {
            try {
                fallback.latest(rest).forEach((key, quote) -> {
                    if (quote != null && wanted.containsKey(key)) {
                        quotes.putIfAbsent(key, quote);
                    }
                });
            } catch (RuntimeException e) {
                log.warn("{} failed: {}", fallback.name(), e.getMessage());
            }
        }
        return quotes;
    }

    /** The fallback's catch-up, while it is being asked; a primary that answers everything needs no catch-up. */
    @Override
    public boolean catchingUp() {
        return fallbackAsked && fallback.catchingUp();
    }

    @Override
    public boolean providesHistory() {
        return fallback.providesHistory();
    }

    @Override
    public List<DailyClose> history(String key, LocalDate from) {
        return fallback.history(key, from);
    }

    @Override
    public List<InstrumentCandidate> search(String query) {
        return fallback.search(query);
    }
}
