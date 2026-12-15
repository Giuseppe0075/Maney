package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.marketdata.model.PriceSource;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * An ISIN-keyed live provider whose price history comes from justETF: quotes, search and the catch-up state are the
 * live provider's, history is {@link JustEtfPriceHistory}'s and is stored as {@link PriceSource#HISTORY} closes.
 */
public class JustEtfHistoryPriceProvider implements PriceProvider {

    private final PriceProvider live;
    private final JustEtfPriceHistory history;

    public JustEtfHistoryPriceProvider(PriceProvider live, JustEtfPriceHistory history) {
        if (live.key() != PriceKey.ISIN) {
            throw new IllegalStateException("justETF's history is by ISIN: the live provider must be too");
        }
        this.live = live;
        this.history = history;
    }

    @Override
    public String name() {
        return live.name();
    }

    @Override
    public PriceKey key() {
        return PriceKey.ISIN;
    }

    @Override
    public Map<String, Quote> latest(Collection<PriceTarget> targets) {
        return live.latest(targets);
    }

    @Override
    public boolean catchingUp() {
        return live.catchingUp();
    }

    @Override
    public boolean providesHistory() {
        return true;
    }

    @Override
    public PriceSource historySource() {
        return PriceSource.HISTORY;
    }

    @Override
    public List<DailyClose> history(String key, LocalDate from) {
        return history.history(key, from);
    }

    @Override
    public List<InstrumentCandidate> search(String query) {
        return live.search(query);
    }
}
