package com.giuseppesica.maney.reporting.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.model.TradeRepository;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.reporting.dto.PortfolioHistoryResponse;
import com.giuseppesica.maney.reporting.dto.PortfolioHistoryResponse.Point;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Market value and cost basis of the user's positions at the end of every day of a range (docs/phase-7-analysis.md,
 * {@code GET /reports/portfolio-history}), by the Phase 4 valuation rules: today at the latest quote, past days at the
 * closes or else at the trades' prices. Trades, closes and quotes are loaded once for the whole range.
 */
@Service
@Transactional(readOnly = true)
public class PortfolioHistoryService {

    static final List<String> RANGES = List.of("1M", "3M", "YTD", "1Y", "ALL");
    static final String DEFAULT_RANGE = "1Y";
    /** Ranges longer than this many days get one point per ISO week. */
    static final int MAX_DAILY_POINTS = 400;

    private final TradeRepository trades;
    private final PriceService priceService;
    private final Clock clock;

    public PortfolioHistoryService(TradeRepository trades, PriceService priceService, Clock clock) {
        this.trades = trades;
        this.priceService = priceService;
        this.clock = clock;
    }

    /** {@code range} is one of {@link #RANGES} (default 1Y); 400 otherwise. */
    public PortfolioHistoryResponse history(Long userId, String rangeParam) {
        String range = rangeParam == null || rangeParam.isBlank()
                ? DEFAULT_RANGE
                : rangeParam.trim().toUpperCase(Locale.ROOT);
        if (!RANGES.contains(range)) {
            throw new BadRequestException("range must be one of " + String.join(", ", RANGES));
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), Valuation.RATE_ZONE);
        List<Trade> userTrades = trades.findAllByUserId(userId);
        LocalDate from = switch (range) {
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
        boolean weekly = ChronoUnit.DAYS.between(from, today) + 1 > MAX_DAILY_POINTS;
        String interval = weekly ? "WEEK" : "DAY";
        if (userTrades.isEmpty()) {
            return new PortfolioHistoryResponse(from, today, interval, List.of());
        }

        Valuation valuation = Valuation.load(userTrades, priceService, from, today);
        Set<Long> ids = valuation.instruments().keySet();
        List<Point> points = new ArrayList<>();
        for (LocalDate date = from; !date.isAfter(today); date = date.plusDays(1)) {
            Point point = pointAt(valuation, ids, date);
            if (point != null) {
                points.add(point);
            }
        }
        return new PortfolioHistoryResponse(from, today, interval, weekly ? lastOfEachWeek(points) : points);
    }

    /** The open positions' value and cost at the end of {@code date}; null when one of them has no value. */
    private static Point pointAt(Valuation valuation, Set<Long> ids, LocalDate date) {
        BigDecimal value = ZERO.setScale(2);
        BigDecimal invested = ZERO.setScale(2);
        boolean estimated = false;
        for (Long id : ids) {
            Valuation.Valued valued = valuation.valueAt(id, date);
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
        return new Point(date, value, invested, estimated);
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
