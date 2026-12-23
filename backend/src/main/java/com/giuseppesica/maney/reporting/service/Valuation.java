package com.giuseppesica.maney.reporting.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.model.TradeSide;
import com.giuseppesica.maney.investments.service.PositionCalculator.Movement;
import com.giuseppesica.maney.investments.service.PositionCalculator.Position;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.service.DailyCloses;
import com.giuseppesica.maney.marketdata.service.LatestPrice;
import com.giuseppesica.maney.marketdata.service.PriceService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The user's trades, daily closes and latest quotes, loaded once, so positions can be valued at many dates without a
 * query each (docs/phase-4-reporting.md, "Valuation rules"):
 * <ul>
 *   <li>the position at the end of a day comes from the trades up to that day, through the weighted average cost of
 *       {@code PositionCalculator};</li>
 *   <li>today it is valued at the latest quote, exactly as {@code /holdings} does;</li>
 *   <li>a past day at the newest close up to 31 days old, else at the unit price of the newest trade up to that day
 *       ({@code estimated}), else not at all.</li>
 * </ul>
 */
final class Valuation {

    /** ECB reference rates are dated in Central European Time, as in the holdings. */
    static final ZoneId RATE_ZONE = ZoneId.of("Europe/Rome");

    /** A trade as the reports see it; amounts in EUR (trades use EUR accounts only). */
    record TradeEvent(LocalDate date, Movement movement, BigDecimal unitPrice) {

        /** Money put into the instrument: amount plus fees of a buy, else 0. */
        BigDecimal inflow() {
            return movement.side() == TradeSide.BUY ? movement.amount().add(movement.fees()) : ZERO;
        }

        /** Money taken out: amount minus fees and taxes of a sell, else 0. */
        BigDecimal outflow() {
            return movement.side() == TradeSide.SELL
                    ? movement.amount().subtract(movement.fees()).subtract(movement.taxes())
                    : ZERO;
        }
    }

    /**
     * A position at a date with its value in EUR, rounded to cents: zero when nothing is held, null when there is no
     * price. {@code estimated} when the price is the unit price of a trade.
     */
    record Valued(Position position, BigDecimal value, boolean estimated) {

        boolean isOpen() {
            return position.isOpen();
        }

        /** Cost basis rounded to cents. */
        BigDecimal cost() {
            return ReportRounding.money(position.cost());
        }
    }

    private final Map<Long, Instrument> instruments;
    private final Map<Long, List<TradeEvent>> trades;
    private final DailyCloses closes;
    private final Map<Long, LatestPrice> quotes;
    private final Map<Long, BigDecimal> quoteEurPerUnit;
    private final Map<Long, BigDecimal> previousCloseEurPrices;
    private final LocalDate today;

    private Valuation(
            Map<Long, Instrument> instruments,
            Map<Long, List<TradeEvent>> trades,
            DailyCloses closes,
            Map<Long, LatestPrice> quotes,
            Map<Long, BigDecimal> quoteEurPerUnit,
            Map<Long, BigDecimal> previousCloseEurPrices,
            LocalDate today) {
        this.instruments = instruments;
        this.trades = trades;
        this.closes = closes;
        this.quotes = quotes;
        this.quoteEurPerUnit = quoteEurPerUnit;
        this.previousCloseEurPrices = previousCloseEurPrices;
        this.today = today;
    }

    /**
     * Loads what valuing {@code userTrades} (in the order they apply) needs for dates from {@code from} to
     * {@code today}: the closes of that range and the latest quotes. A few queries in all.
     */
    static Valuation load(List<Trade> userTrades, PriceService priceService, LocalDate from, LocalDate today) {
        return load(userTrades, priceService, from, today, null);
    }

    /** Like {@link #load(List, PriceService, LocalDate, LocalDate)}, with quotes already read (null reads them). */
    static Valuation load(
            List<Trade> userTrades,
            PriceService priceService,
            LocalDate from,
            LocalDate today,
            Map<Long, LatestPrice> latestQuotes) {
        Map<Long, Instrument> instruments = new LinkedHashMap<>();
        Map<Long, List<TradeEvent>> trades = new HashMap<>();
        for (Trade t : userTrades) {
            Instrument instrument = t.getInstrument();
            instruments.putIfAbsent(instrument.getId(), instrument);
            Movement movement = new Movement(t.getSide(), t.getQuantity(), t.getAmount(), t.getFees(), t.getTaxes());
            BigDecimal unitPrice = t.getAmount().divide(t.getQuantity(), ReportRounding.PRECISION);
            trades.computeIfAbsent(instrument.getId(), id -> new ArrayList<>())
                    .add(new TradeEvent(t.getTransaction().getOccurredOn(), movement, unitPrice));
        }
        DailyCloses closes = priceService.dailyCloses(instruments.keySet(), from, today);
        Map<Long, LatestPrice> quotes = latestQuotes != null ? latestQuotes : priceService.latest(instruments.keySet());
        Map<Long, BigDecimal> eurPerUnit = new HashMap<>();
        quotes.forEach((id, quote) -> priceService
                .toEur(
                        BigDecimal.ONE,
                        quote.currency(),
                        quote.quotedAt().atZone(RATE_ZONE).toLocalDate())
                .ifPresent(rate -> eurPerUnit.put(id, rate)));
        Map<Long, BigDecimal> previousPrices = priceService.previousCloseEurPrices(quotes, RATE_ZONE);
        return new Valuation(instruments, trades, closes, quotes, eurPerUnit, previousPrices, today);
    }

    /** The traded instruments, in the order of their first trade. */
    Map<Long, Instrument> instruments() {
        return instruments;
    }

    /** The trades of an instrument in the order they apply. */
    List<TradeEvent> trades(Long instrumentId) {
        return trades.getOrDefault(instrumentId, List.of());
    }

    /** The date of the instrument's first trade. */
    LocalDate firstTradeDate(Long instrumentId) {
        return trades(instrumentId).getFirst().date();
    }

    /** What is held at the end of {@code date}. */
    Position positionAt(Long instrumentId, LocalDate date) {
        Position position = Position.EMPTY;
        for (TradeEvent t : trades(instrumentId)) {
            if (t.date().isAfter(date)) {
                break;
            }
            position = position.apply(t.movement());
        }
        return position;
    }

    /** The position at the end of {@code date}, valued by the rules in the class doc. */
    Valued valueAt(Long instrumentId, LocalDate date) {
        Position position = positionAt(instrumentId, date);
        if (!position.isOpen()) {
            return new Valued(position, ZERO.setScale(2), false);
        }
        if (!date.isBefore(today)) {
            BigDecimal price = quotePrice(instrumentId);
            return new Valued(position, price == null ? null : valueOf(position, price), false);
        }
        BigDecimal close = closes.eurPrice(instrumentId, date).orElse(null);
        if (close != null) {
            return new Valued(position, valueOf(position, close), false);
        }
        BigDecimal tradePrice = lastTradePrice(instrumentId, date, false);
        return new Valued(position, tradePrice == null ? null : valueOf(position, tradePrice), tradePrice != null);
    }

    /**
     * The position held at the end of {@code date}, valued during that day at {@code eurPerUnit}; when that is null, at
     * the price of the end of the day before, else at a trade's price ({@code estimated}).
     */
    Valued valueDuring(Long instrumentId, LocalDate date, BigDecimal eurPerUnit) {
        Position position = positionAt(instrumentId, date);
        BigDecimal price = eurPerUnit != null
                ? eurPerUnit
                : closes.eurPrice(instrumentId, date.minusDays(1)).orElse(null);
        if (price != null) {
            return new Valued(position, valueOf(position, price), false);
        }
        BigDecimal tradePrice = lastTradePrice(instrumentId, date, false);
        return new Valued(position, tradePrice == null ? null : valueOf(position, tradePrice), tradePrice != null);
    }

    /** The time of the newest latest quote among {@code instrumentIds}; null when none has one. */
    Instant newestQuote(Collection<Long> instrumentIds) {
        return instrumentIds.stream()
                .map(quotes::get)
                .filter(Objects::nonNull)
                .map(LatestPrice::quotedAt)
                .max(Comparator.naturalOrder())
                .orElse(null);
    }

    /**
     * Like {@link #valueAt}, but on a day the instrument was traded its value uses that day's (last) trade price: the
     * value at a sub-period boundary of the time-weighted return.
     */
    Valued valueAtBoundary(Long instrumentId, LocalDate date) {
        BigDecimal tradePrice = lastTradePrice(instrumentId, date, true);
        if (tradePrice == null) {
            return valueAt(instrumentId, date);
        }
        return atTradePrice(positionAt(instrumentId, date), tradePrice);
    }

    /**
     * What was held before the trades of {@code date}, at the same price as {@link #valueAtBoundary}, so that the two
     * differ only by what was traded that day.
     */
    Valued valueBeforeTrades(Long instrumentId, LocalDate date) {
        BigDecimal tradePrice = lastTradePrice(instrumentId, date, true);
        if (tradePrice == null) {
            return valueAt(instrumentId, date);
        }
        return atTradePrice(positionAt(instrumentId, date.minusDays(1)), tradePrice);
    }

    private static Valued atTradePrice(Position position, BigDecimal tradePrice) {
        return new Valued(position, position.isOpen() ? valueOf(position, tradePrice) : ZERO.setScale(2), false);
    }

    /**
     * The value at the latest quote's previous close ({@link PriceService#previousCloseEurPrices}: the quote's previous
     * close, else the last stored close before the quote's day), for the quantity held at the end of {@code date}; null
     * when there is neither, or no FX rate. The start of the 1D period, the same price the holdings' day change starts
     * from, so that its gain is the day change.
     */
    BigDecimal valueAtPreviousClose(Long instrumentId, LocalDate date) {
        BigDecimal previousPrice = previousCloseEurPrices.get(instrumentId);
        if (previousPrice == null || quotePrice(instrumentId) == null) {
            return null;
        }
        Position position = positionAt(instrumentId, date);
        return position.isOpen() ? valueOf(position, previousPrice) : ZERO.setScale(2);
    }

    /** EUR per unit at the latest quote's previous close (see {@link #valueAtPreviousClose}); null when none. */
    BigDecimal previousClosePrice(Long instrumentId) {
        return previousCloseEurPrices.get(instrumentId);
    }

    /** EUR per unit at the latest quote, as the holdings compute it; null without a quote or FX rate. */
    private BigDecimal quotePrice(Long instrumentId) {
        LatestPrice quote = quotes.get(instrumentId);
        BigDecimal eurPerUnit = quoteEurPerUnit.get(instrumentId);
        return quote == null || eurPerUnit == null ? null : quote.price().multiply(eurPerUnit);
    }

    /** Unit price of the newest trade up to {@code date} (only on {@code date} if {@code sameDay}); null if none. */
    private BigDecimal lastTradePrice(Long instrumentId, LocalDate date, boolean sameDay) {
        BigDecimal price = null;
        for (TradeEvent t : trades(instrumentId)) {
            if (t.date().isAfter(date)) {
                break;
            }
            if (!sameDay || t.date().equals(date)) {
                price = t.unitPrice();
            }
        }
        return price;
    }

    private static BigDecimal valueOf(Position position, BigDecimal eurPerUnit) {
        return ReportRounding.money(position.quantity().multiply(eurPerUnit));
    }
}
