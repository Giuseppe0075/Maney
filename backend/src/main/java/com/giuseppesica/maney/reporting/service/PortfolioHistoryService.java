package com.giuseppesica.maney.reporting.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.config.ManeyProperties;
import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.model.TradeRepository;
import com.giuseppesica.maney.marketdata.service.MarketCalendar;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.reporting.dto.PortfolioHistoryResponse;
import com.giuseppesica.maney.reporting.dto.PortfolioHistoryResponse.Point;
import com.giuseppesica.maney.reporting.service.Valuation.TradeEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Market value and cost basis of the user's positions at the end of every day of a range (docs/phase-7-analysis.md,
 * {@code GET /reports/portfolio-history}), by the Phase 4 valuation rules: today at the latest quote, past days at the
 * closes or else at the trades' prices. Trades, closes and quotes are loaded once for the whole range. Ranges up to a
 * month also have points within the days that have intraday quotes ({@link IntradayDetail}); 1D follows the last session
 * quote by quote instead ({@link IntradayHistory}).
 */
@Service
@Transactional(readOnly = true)
public class PortfolioHistoryService {

    static final List<String> RANGES = List.of("1D", "1W", "1M", "3M", "YTD", "1Y", "ALL");
    static final String DEFAULT_RANGE = "1Y";
    /** Ranges longer than this many days get one point per ISO week. */
    static final int MAX_DAILY_POINTS = 400;
    /** The oldest {@code from} of a custom range. */
    static final LocalDate EARLIEST_FROM = LocalDate.of(2000, 1, 1);

    private final TradeRepository trades;
    private final PriceService priceService;
    private final MarketCalendar calendar;
    private final Clock clock;

    public PortfolioHistoryService(
            TradeRepository trades, PriceService priceService, ManeyProperties properties, Clock clock) {
        this.trades = trades;
        this.priceService = priceService;
        this.calendar = MarketCalendar.of(properties.marketData());
        this.clock = clock;
    }

    /**
     * A custom range when {@code fromParam} or {@code toParam} is given (both then required, as {@code yyyy-MM-dd},
     * {@code range} ignored), else {@code range}, one of {@link #RANGES} (default 1Y). 400 otherwise.
     */
    public PortfolioHistoryResponse history(Long userId, String rangeParam, String fromParam, String toParam) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), Valuation.RATE_ZONE);
        if (fromParam != null || toParam != null) {
            if (fromParam == null || toParam == null) {
                throw new BadRequestException("from and to must be given together");
            }
            LocalDate from = date("from", fromParam);
            LocalDate to = date("to", toParam);
            if (from.isAfter(to)) {
                throw new BadRequestException("from must not be after to");
            }
            if (to.isAfter(today)) {
                throw new BadRequestException("to must not be after today");
            }
            if (from.isBefore(EARLIEST_FROM)) {
                throw new BadRequestException("from must not be before " + EARLIEST_FROM);
            }
            return daily(trades.findAllByUserId(userId), from, to, today);
        }
        String range = rangeParam == null || rangeParam.isBlank()
                ? DEFAULT_RANGE
                : rangeParam.trim().toUpperCase(Locale.ROOT);
        if (!RANGES.contains(range)) {
            throw new BadRequestException("range must be one of " + String.join(", ", RANGES));
        }
        List<Trade> userTrades = trades.findAllByUserId(userId);
        if (range.equals("1D")) {
            return IntradayHistory.of(userTrades, priceService, calendar, today);
        }
        LocalDate from = switch (range) {
            case "1W" -> today.minusDays(7);
            case "1M" -> today.minusMonths(1);
            case "3M" -> today.minusMonths(3);
            case "YTD" -> LocalDate.of(today.getYear() - 1, 12, 31);
            case "1Y" -> today.minusYears(1);
            default ->
                userTrades.isEmpty()
                        ? today
                        : userTrades.getFirst().getTransaction().getOccurredOn().minusDays(1);
        };
        if (from.isAfter(today)) {
            // Only trades dated in the future: nothing to show yet.
            from = today;
        }
        return daily(userTrades, from, today, today);
    }

    /**
     * A point at the end of every day from {@code from} to {@code to}, or of every ISO week past 400 days; in a short
     * range also the points {@link IntradayDetail} finds within the days after {@code from}.
     */
    private PortfolioHistoryResponse daily(List<Trade> userTrades, LocalDate from, LocalDate to, LocalDate today) {
        long days = ChronoUnit.DAYS.between(from, to);
        boolean weekly = days + 1 > MAX_DAILY_POINTS;
        String interval = weekly ? "WEEK" : "DAY";
        if (userTrades.isEmpty()) {
            return new PortfolioHistoryResponse(from, to, interval, null, List.of());
        }

        // Closes up to today, though only those up to to are used: today's point uses the latest quotes instead.
        Valuation valuation = Valuation.load(userTrades, priceService, from, today);
        Set<Long> ids = valuation.instruments().keySet();
        Map<LocalDate, List<TradeEvent>> tradesByDate = ids.stream()
                .flatMap(id -> valuation.trades(id).stream())
                .collect(Collectors.groupingBy(TradeEvent::date));
        IntradayDetail detail =
                IntradayDetail.load(ids, from.plusDays(1), to, IntradayDetail.stepFor(days), priceService, calendar);
        Day start = dayAt(ids, id -> valuation.valueAt(id, from));
        PeriodGain.Flows flows = PeriodGain.Flows.NONE;
        List<Point> points = new ArrayList<>();
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            if (date.isAfter(from)) {
                // The start value is that of the end of from: its trades are already in it.
                for (TradeEvent trade : tradesByDate.getOrDefault(date, List.of())) {
                    flows = flows.plus(trade);
                }
            }
            LocalDate day = date;
            List<Long> held = ids.stream()
                    .filter(id -> valuation.positionAt(id, day).isOpen())
                    .toList();
            // Today ends, for now, at its newest quote.
            Instant latest = day.equals(today) ? valuation.newestQuote(held) : null;
            List<Instant> moments = day.equals(from) ? List.of() : detail.moments(day, held, latest);
            for (Instant at : moments) {
                Day during = dayAt(held, id -> valuation.valueDuring(id, day, detail.price(id, day, at)));
                addPoint(points, day, at, start, during, flows);
            }
            addPoint(
                    points,
                    day,
                    moments.isEmpty() ? null : latest,
                    start,
                    dayAt(held, id -> valuation.valueAt(id, day)),
                    flows);
        }
        return new PortfolioHistoryResponse(from, to, interval, null, weekly ? lastOfEachWeek(points) : points);
    }

    /** A moment without a value is left out. */
    private static void addPoint(
            List<Point> points, LocalDate date, Instant at, Day start, Day day, PeriodGain.Flows flows) {
        if (day == null) {
            return;
        }
        PeriodGain result = PeriodGain.of(start == null ? null : start.value(), day.value(), flows);
        points.add(new Point(
                date,
                at,
                day.value(),
                day.invested(),
                day.estimated(),
                result.gain(),
                result.returnOnInvested(),
                ReportRounding.money(flows.bought())));
    }

    private static LocalDate date(String name, String value) {
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new BadRequestException(name + " must be a date like 2026-01-31");
        }
    }

    private record Day(BigDecimal value, BigDecimal invested, boolean estimated) {}

    /** The open positions' value and cost, each valued by {@code valuedAt}; null when one of them has no value. */
    private static Day dayAt(Collection<Long> ids, Function<Long, Valuation.Valued> valuedAt) {
        BigDecimal value = ZERO.setScale(2);
        BigDecimal invested = ZERO.setScale(2);
        boolean estimated = false;
        for (Long id : ids) {
            Valuation.Valued valued = valuedAt.apply(id);
            if (!valued.isOpen()) {
                continue;
            }
            if (valued.value() == null) {
                return null;
            }
            value = value.add(valued.value());
            invested = invested.add(valued.cost());
            estimated |= valued.estimated();
        }
        return new Day(value, invested, estimated);
    }

    /** The last point of each ISO week, in order; the last one is {@code to} when it has a value. */
    private static List<Point> lastOfEachWeek(List<Point> points) {
        Map<Long, Point> byWeek = new LinkedHashMap<>();
        for (Point p : points) {
            long week =
                    p.date().get(IsoFields.WEEK_BASED_YEAR) * 100L + p.date().get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
            byWeek.put(week, p);
        }
        return List.copyOf(byWeek.values());
    }
}
