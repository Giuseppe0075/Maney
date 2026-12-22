package com.giuseppesica.maney.reporting.service;

import com.giuseppesica.maney.marketdata.service.EurRates;
import com.giuseppesica.maney.marketdata.service.IntradayPrice;
import com.giuseppesica.maney.marketdata.service.MarketCalendar;
import com.giuseppesica.maney.marketdata.service.PriceService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The moments within the days of a short range of the portfolio history, and the prices at them, from the intraday
 * quotes (docs/phase-7-analysis.md, "Detail within the days"). The moments are round times counted from the market open,
 * {@link #stepFor} apart; one exists only when a held instrument was quoted in the step before it, so days without
 * stored quotes have none.
 */
final class IntradayDetail {

    static final int HOURLY_DAYS = 8;
    static final int THREE_HOURLY_DAYS = 31;

    private final Duration step;
    private final MarketCalendar calendar;
    /** EUR per unit by quote time, by instrument. */
    private final Map<Long, NavigableMap<Instant, BigDecimal>> prices;

    private IntradayDetail(
            Duration step, MarketCalendar calendar, Map<Long, NavigableMap<Instant, BigDecimal>> prices) {
        this.step = step;
        this.calendar = calendar;
        this.prices = prices;
    }

    /** How far apart the moments of a range of {@code days} days are; null when its days have their end only. */
    static Duration stepFor(long days) {
        if (days <= HOURLY_DAYS) {
            return Duration.ofHours(1);
        }
        return days <= THREE_HOURLY_DAYS ? Duration.ofHours(3) : null;
    }

    /** The detail of the days from {@code from} to {@code to}, both included; none at all when {@code step} is null. */
    static IntradayDetail load(
            Collection<Long> instrumentIds,
            LocalDate from,
            LocalDate to,
            Duration step,
            PriceService priceService,
            MarketCalendar calendar) {
        Map<Long, NavigableMap<Instant, BigDecimal>> prices = new HashMap<>();
        if (step != null) {
            List<IntradayPrice> quotes = priceService.intradayEvery(step, instrumentIds, from, to, calendar);
            EurRates rates = priceService.eurRates(
                    quotes.stream().map(IntradayPrice::currency).collect(Collectors.toSet()), from, to);
            for (IntradayPrice q : quotes) {
                rates.toEur(
                                q.price(),
                                q.currency(),
                                q.quotedAt().atZone(Valuation.RATE_ZONE).toLocalDate())
                        .ifPresent(price -> prices.computeIfAbsent(q.instrumentId(), id -> new TreeMap<>())
                                .put(q.quotedAt(), price));
            }
        }
        return new IntradayDetail(step, calendar, prices);
    }

    /** The moments of {@code day} before both the market close and {@code end} (null: no other end). */
    List<Instant> moments(LocalDate day, Collection<Long> held, Instant end) {
        List<Instant> moments = new ArrayList<>();
        if (step == null) {
            return moments;
        }
        Instant close = calendar.closeAt(day);
        Instant limit = end != null && end.isBefore(close) ? end : close;
        Instant start = calendar.openAt(day);
        for (Instant at = start.plus(step); at.isBefore(limit); start = at, at = at.plus(step)) {
            Instant stepStart = start;
            Instant stepEnd = at;
            boolean quoted = held.stream()
                    .map(prices::get)
                    .anyMatch(p -> p != null
                            && !p.subMap(stepStart, true, stepEnd, false).isEmpty());
            if (quoted) {
                moments.add(at);
            }
        }
        return moments;
    }

    /** EUR per unit at the newest quote of {@code day} before {@code at}; null when there is none. */
    BigDecimal price(Long instrumentId, LocalDate day, Instant at) {
        NavigableMap<Instant, BigDecimal> quotes = prices.get(instrumentId);
        Map.Entry<Instant, BigDecimal> quote = quotes == null ? null : quotes.lowerEntry(at);
        return quote == null
                        || quote.getKey().atZone(calendar.zone()).toLocalDate().isBefore(day)
                ? null
                : quote.getValue();
    }
}
