package com.giuseppesica.maney.reporting.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.service.PositionCalculator.Position;
import com.giuseppesica.maney.marketdata.service.DailyClose;
import com.giuseppesica.maney.marketdata.service.IntradayPrice;
import com.giuseppesica.maney.marketdata.service.LatestPrice;
import com.giuseppesica.maney.marketdata.service.MarketCalendar;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.reporting.dto.PortfolioHistoryResponse;
import com.giuseppesica.maney.reporting.dto.PortfolioHistoryResponse.Point;
import com.giuseppesica.maney.reporting.service.Valuation.TradeEvent;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * The 1D range of the portfolio history (docs/phase-7-analysis.md): the value of the positions during the last session
 * with quotes, from the intraday quotes the refreshes store.
 * <ul>
 *   <li>The session day is the market-zone date of the newest latest quote among the instruments held today (on a
 *       weekend or holiday, the last day with a quote).</li>
 *   <li>Positions are those held at the end of that day; {@code invested} is their cost basis on every point.</li>
 *   <li>Each instrument starts at a base price: when its latest quote is of the session day, the price its day change
 *       starts from ({@link PriceService#previousCloseEurPrices}: the quote's previous close, else the last stored
 *       close before the day); when that quote is older, its price (it did not trade that day); without a quote, the
 *       last close before the day.</li>
 *   <li>The gain starts from the positions held at the end of the day before, at the same base prices, with the
 *       session day's trades as money put in or taken out.</li>
 *   <li>Points: the market open at the base prices, then one per stored quote time (each instrument at its newest
 *       intraday price up to then, else its base), the last one in each {@link #BUCKET}, then the latest quotes.</li>
 * </ul>
 * Prices convert to EUR at the ECB rate of the day they were quoted on, like Valuation does for quotes, so the last
 * point is the value the holdings show. A previous close converts at the rate of its own day (the trading day before
 * the quote) and a stored close at the rate of its date. When every held instrument's latest quote is of the session
 * day, the first point is therefore the 1D start of the performance and the holdings' value minus their day change. An
 * instrument whose quote predates the session day starts at that quote's price instead: it adds nothing to the chart,
 * while the holdings may still show that older quote's day change.
 */
final class IntradayHistory {

    static final String INTERVAL = "INTRADAY";
    /** Of the stored quote times within one bucket only the last makes a point: at most ~170 points a day. */
    static final Duration BUCKET = Duration.ofMinutes(5);

    private final PriceService priceService;
    private final MarketCalendar calendar;
    private final Map<RateKey, Optional<BigDecimal>> eurPerUnit = new HashMap<>();

    private record RateKey(String currency, LocalDate date) {}

    private IntradayHistory(PriceService priceService, MarketCalendar calendar) {
        this.priceService = priceService;
        this.calendar = calendar;
    }

    /** The 1D history of {@code userTrades} (in the order they apply); {@code today} in Valuation's rate zone. */
    static PortfolioHistoryResponse of(
            List<Trade> userTrades, PriceService priceService, MarketCalendar calendar, LocalDate today) {
        return new IntradayHistory(priceService, calendar).history(userTrades, today);
    }

    private PortfolioHistoryResponse history(List<Trade> userTrades, LocalDate today) {
        if (userTrades.isEmpty()) {
            return response(today, List.of());
        }
        Set<Long> traded = new LinkedHashSet<>();
        userTrades.forEach(t -> traded.add(t.getInstrument().getId()));
        Map<Long, LatestPrice> latest = priceService.latest(traded);
        Valuation valuation = Valuation.load(userTrades, priceService, today, today, latest);

        Instant sessionEnd = traded.stream()
                .filter(id -> valuation.positionAt(id, today).isOpen())
                .map(latest::get)
                .filter(Objects::nonNull)
                .map(LatestPrice::quotedAt)
                .max(Comparator.naturalOrder())
                .orElse(null);
        if (sessionEnd == null) {
            return response(today, List.of());
        }
        LocalDate day = sessionEnd.atZone(calendar.zone()).toLocalDate();

        Map<Long, Position> held = new LinkedHashMap<>();
        BigDecimal invested = ZERO.setScale(2);
        for (Long id : traded) {
            Position position = valuation.positionAt(id, day);
            if (position.isOpen()) {
                held.put(id, position);
                invested = invested.add(ReportRounding.money(position.cost()));
            }
        }

        // Held the evening before, so also what was sold off during the session.
        Map<Long, Position> before = new LinkedHashMap<>();
        PeriodGain.Flows flows = PeriodGain.Flows.NONE;
        for (Long id : traded) {
            Position position = valuation.positionAt(id, day.minusDays(1));
            if (position.isOpen()) {
                before.put(id, position);
            }
            for (TradeEvent trade : valuation.trades(id)) {
                if (trade.date().equals(day)) {
                    flows = flows.plus(trade);
                }
            }
        }
        Set<Long> priced = new LinkedHashSet<>(held.keySet());
        priced.addAll(before.keySet());
        Map<Long, BigDecimal> base = basePrices(priced, latest, valuation, day);
        Session session = new Session(day, invested, value(before, base::get), flows);
        Map<Long, BigDecimal> last = new HashMap<>();
        held.keySet().forEach(id -> {
            LatestPrice quote = latest.get(id);
            BigDecimal price = quote == null ? null : toEur(quote.price(), quote.currency(), quote.quotedAt());
            if (price != null) {
                last.put(id, price);
            }
        });
        Map<Long, NavigableMap<Instant, BigDecimal>> intraday = new HashMap<>();
        Instant dayStart = day.atStartOfDay(calendar.zone()).toInstant();
        for (IntradayPrice p : priceService.intraday(held.keySet(), dayStart, sessionEnd)) {
            BigDecimal price = toEur(p.price(), p.currency(), p.quotedAt());
            if (price != null) {
                intraday.computeIfAbsent(p.instrumentId(), id -> new TreeMap<>())
                        .put(p.quotedAt(), price);
            }
        }

        Instant open = calendar.openAt(day);
        List<Point> points = new ArrayList<>();
        if (open.isBefore(sessionEnd)) {
            session.addPoint(points, open, value(held, base::get));
        }
        for (Instant at : snapshotTimes(intraday, open, sessionEnd)) {
            session.addPoint(points, at, value(held, id -> {
                NavigableMap<Instant, BigDecimal> prices = intraday.get(id);
                Map.Entry<Instant, BigDecimal> price = prices == null ? null : prices.floorEntry(at);
                return price != null ? price.getValue() : base.get(id);
            }));
        }
        session.addPoint(points, sessionEnd, value(held, last::get));
        return response(day, points);
    }

    private PortfolioHistoryResponse response(LocalDate day, List<Point> points) {
        return new PortfolioHistoryResponse(
                day,
                day,
                INTERVAL,
                new PortfolioHistoryResponse.Session(calendar.openAt(day), calendar.closeAt(day)),
                points);
    }

    /** EUR per unit at the start of {@code day}, by the rule in the class doc; instruments without one are missing. */
    private Map<Long, BigDecimal> basePrices(
            Set<Long> ids, Map<Long, LatestPrice> latest, Valuation valuation, LocalDate day) {
        Map<Long, DailyClose> closes = priceService.closesBefore(ids, day);
        Map<Long, BigDecimal> base = new HashMap<>();
        for (Long id : ids) {
            LatestPrice quote = latest.get(id);
            LocalDate quoteDay = quote == null
                    ? null
                    : quote.quotedAt().atZone(calendar.zone()).toLocalDate();
            BigDecimal price = null;
            if (quoteDay != null && quoteDay.isBefore(day)) {
                price = toEur(quote.price(), quote.currency(), quote.quotedAt());
            } else if (quoteDay != null) {
                // A quote of the session day starts where the holdings' day change starts.
                price = valuation.previousClosePrice(id);
            } else if (closes.containsKey(id)) {
                DailyClose close = closes.get(id);
                price = toEur(close.close(), close.currency(), close.date());
            }
            if (price != null) {
                base.put(id, price);
            }
        }
        return base;
    }

    /**
     * The stored quote times after the open and before {@code sessionEnd}, the last one of each {@link #BUCKET}; the
     * bucket of {@code sessionEnd} is left to the final point.
     */
    private static List<Instant> snapshotTimes(
            Map<Long, NavigableMap<Instant, BigDecimal>> intraday, Instant open, Instant sessionEnd) {
        long bucketSeconds = BUCKET.toSeconds();
        TreeMap<Long, Instant> lastPerBucket = new TreeMap<>();
        for (NavigableMap<Instant, BigDecimal> prices : intraday.values()) {
            for (Instant at : prices.subMap(open, false, sessionEnd, false).keySet()) {
                lastPerBucket.merge(
                        Math.floorDiv(at.getEpochSecond(), bucketSeconds), at, (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        lastPerBucket.remove(Math.floorDiv(sessionEnd.getEpochSecond(), bucketSeconds));
        return List.copyOf(lastPerBucket.values());
    }

    /** The positions' value at these EUR unit prices, rounded per position as Valuation does; null if one is missing. */
    private static BigDecimal value(Map<Long, Position> held, Function<Long, BigDecimal> eurPerUnit) {
        BigDecimal total = ZERO.setScale(2);
        for (Map.Entry<Long, Position> e : held.entrySet()) {
            BigDecimal price = eurPerUnit.apply(e.getKey());
            if (price == null) {
                return null;
            }
            total = total.add(ReportRounding.money(e.getValue().quantity().multiply(price)));
        }
        return total;
    }

    /** What every point of the session shares; {@code startValue} is null when a position has no base price. */
    private record Session(LocalDate day, BigDecimal invested, BigDecimal startValue, PeriodGain.Flows flows) {

        /** A point without a value is left out, like a day without one in the daily ranges. */
        void addPoint(List<Point> points, Instant at, BigDecimal value) {
            if (value == null) {
                return;
            }
            PeriodGain result = PeriodGain.of(startValue, value, flows);
            points.add(new Point(
                    day,
                    at,
                    value,
                    invested,
                    false,
                    result.gain(),
                    result.returnOnInvested(),
                    ReportRounding.money(flows.bought())));
        }
    }

    /** {@code amount} in EUR at the ECB rate of the day of {@code quotedAt} (in Valuation's rate zone); null if none. */
    private BigDecimal toEur(BigDecimal amount, String currency, Instant quotedAt) {
        return toEur(amount, currency, quotedAt.atZone(Valuation.RATE_ZONE).toLocalDate());
    }

    /** {@code amount} in EUR at the ECB rate of {@code date} (or the last one before it); null if none. */
    private BigDecimal toEur(BigDecimal amount, String currency, LocalDate date) {
        return eurPerUnit
                .computeIfAbsent(new RateKey(currency, date), key -> priceService.toEur(BigDecimal.ONE, currency, date))
                .map(amount::multiply)
                .orElse(null);
    }
}
