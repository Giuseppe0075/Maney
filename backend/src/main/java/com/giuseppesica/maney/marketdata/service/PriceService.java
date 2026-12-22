package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.marketdata.model.FxRate;
import com.giuseppesica.maney.marketdata.model.FxRateRepository;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDaily;
import com.giuseppesica.maney.marketdata.model.InstrumentPriceDailyRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteIntradayRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentQuoteRepository;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read side of market data for other packages: instruments, latest and intraday quotes, closes and conversion to EUR.
 */
@Service
@Transactional(readOnly = true)
public class PriceService {

    public static final String BASE_CURRENCY = "EUR";
    private static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    private final InstrumentRepository instruments;
    private final InstrumentQuoteRepository quotes;
    private final InstrumentQuoteIntradayRepository intradayQuotes;
    private final FxRateRepository fxRates;
    private final InstrumentPriceDailyRepository dailyPrices;

    public PriceService(
            InstrumentRepository instruments,
            InstrumentQuoteRepository quotes,
            InstrumentQuoteIntradayRepository intradayQuotes,
            FxRateRepository fxRates,
            InstrumentPriceDailyRepository dailyPrices) {
        this.instruments = instruments;
        this.quotes = quotes;
        this.intradayQuotes = intradayQuotes;
        this.fxRates = fxRates;
        this.dailyPrices = dailyPrices;
    }

    /** The instrument entity, for packages that reference it (trades); 404 if it is not in the user's list. */
    public Instrument instrument(Long userId, Long id) {
        return instruments.findLinked(userId, id).orElseThrow(() -> new NotFoundException("Instrument not found"));
    }

    /** Latest quotes by instrument id; instruments without a quote are missing from the map. */
    public Map<Long, LatestPrice> latest(Collection<Long> instrumentIds) {
        if (instrumentIds.isEmpty()) {
            return Map.of();
        }
        return quotes.findByInstrumentIdIn(instrumentIds).stream()
                .map(q -> new LatestPrice(
                        q.getInstrumentId(),
                        q.getPrice(),
                        q.getCurrency(),
                        q.getPreviousClose(),
                        q.getQuotedAt(),
                        q.getFetchedAt()))
                .collect(Collectors.toMap(LatestPrice::instrumentId, Function.identity()));
    }

    /**
     * The quotes of {@code instrumentIds} stored between {@code from} and {@code to} (inclusive), oldest first. Only
     * the last {@link MarketDataStore#INTRADAY_RETENTION} are kept.
     */
    public List<IntradayPrice> intraday(Collection<Long> instrumentIds, Instant from, Instant to) {
        if (instrumentIds.isEmpty() || to.isBefore(from)) {
            return List.of();
        }
        return intradayQuotes.findByInstrumentIdInAndQuotedAtBetweenOrderByQuotedAtAsc(instrumentIds, from, to).stream()
                .map(q -> new IntradayPrice(q.getInstrumentId(), q.getQuotedAt(), q.getPrice(), q.getCurrency()))
                .toList();
    }

    /**
     * Like {@link #intraday} for the days from {@code from} to {@code to}, both included, but only the last quote of
     * each {@code step} counted from the market open: with the app open there is a quote a minute.
     */
    public List<IntradayPrice> intradayEvery(
            Duration step, Collection<Long> instrumentIds, LocalDate from, LocalDate to, MarketCalendar calendar) {
        if (instrumentIds.isEmpty() || to.isBefore(from)) {
            return List.of();
        }
        return intradayQuotes
                .findLastOfEachStep(
                        instrumentIds,
                        from.atStartOfDay(calendar.zone()).toInstant(),
                        to.plusDays(1).atStartOfDay(calendar.zone()).toInstant(),
                        step.toString(),
                        calendar.zone().getId(),
                        calendar.openAt(from).atZone(calendar.zone()).toLocalDateTime())
                .stream()
                .map(q -> new IntradayPrice(q.getInstrumentId(), q.getQuotedAt(), q.getPrice(), q.getCurrency()))
                .toList();
    }

    /**
     * Per instrument, the newest close strictly before {@code date} and at most {@value DailyCloses#MAX_AGE_DAYS} days
     * before it, in the close's own currency; instruments without one are missing from the map.
     */
    public Map<Long, DailyClose> closesBefore(Collection<Long> instrumentIds, LocalDate date) {
        Map<Long, DailyClose> newest = new HashMap<>();
        if (instrumentIds.isEmpty()) {
            return newest;
        }
        for (InstrumentPriceDaily row : dailyPrices.findByInstrumentIdInAndPriceDateBetween(
                instrumentIds, date.minusDays(DailyCloses.MAX_AGE_DAYS), date.minusDays(1))) {
            DailyClose current = newest.get(row.getInstrumentId());
            if (current == null || row.getPriceDate().isAfter(current.date())) {
                newest.put(
                        row.getInstrumentId(), new DailyClose(row.getPriceDate(), row.getClose(), row.getCurrency()));
            }
        }
        return newest;
    }

    /** Rounds a price for display: 4 decimals, 6 for prices under 1 (see the API conventions). Null stays null. */
    public static BigDecimal displayPrice(BigDecimal price) {
        if (price == null) {
            return null;
        }
        int scale = price.abs().compareTo(BigDecimal.ONE) < 0 ? 6 : 4;
        return price.setScale(scale, RoundingMode.HALF_EVEN);
    }

    /**
     * Converts {@code amount} from {@code currency} to EUR at the ECB rate of {@code date}, or of the last business day
     * before it. Empty when no rate is known. Not rounded: round when displaying.
     */
    public Optional<BigDecimal> toEur(BigDecimal amount, String currency, LocalDate date) {
        if (BASE_CURRENCY.equals(currency)) {
            return Optional.of(amount);
        }
        return fxRates.findFirstByCurrencyAndRateDateLessThanEqualOrderByRateDateDesc(currency, date)
                .map(r -> amount.divide(r.getRate(), PRECISION));
    }

    /**
     * EUR per unit of a quote's previous close, where {@code quoteDay} is the day of the quote's own rate: the ECB rate
     * of the trading day before it ({@link MarketCalendar#previousTradingDay}, or the last rate before that day), so the
     * previous close is converted at the rate of its own day. When no rate that old is known, the quote day's rate.
     * Empty when no rate is known at all; 1 for EUR. Exchange holidays are ignored, so after a holiday the previous
     * close converts at the holiday's ECB rate (in practice the rate of the last publication on or before it).
     */
    public Optional<BigDecimal> previousCloseEurPerUnit(String currency, LocalDate quoteDay) {
        return toEur(BigDecimal.ONE, currency, MarketCalendar.previousTradingDay(quoteDay))
                .or(() -> toEur(BigDecimal.ONE, currency, quoteDay));
    }

    /**
     * The EUR price per unit at each quote's previous close: the start of its day change, shared by the holdings, the
     * 1D performance and the 1D chart (docs/phase-3-investments.md, "Day change"). The quote's {@code previousClose} at
     * {@link #previousCloseEurPerUnit}; without one, the newest stored close strictly before the quote's day (at most
     * {@value DailyCloses#MAX_AGE_DAYS} days old, see {@link #closesBefore}), in its own currency, at the ECB rate on or
     * before that close's date. The quote's day is its date in {@code rateZone}. Instruments with neither (or without a
     * rate) are missing from the map. One query per distinct quote day that lacks previous closes, plus the rates.
     */
    public Map<Long, BigDecimal> previousCloseEurPrices(Map<Long, LatestPrice> quotes, ZoneId rateZone) {
        Map<Long, BigDecimal> prices = new HashMap<>();
        Map<LocalDate, Set<Long>> withoutPreviousClose = new HashMap<>();
        for (LatestPrice quote : quotes.values()) {
            LocalDate quoteDay = quote.quotedAt().atZone(rateZone).toLocalDate();
            if (quote.previousClose() != null) {
                previousCloseEurPerUnit(quote.currency(), quoteDay)
                        .ifPresent(rate -> prices.put(
                                quote.instrumentId(), quote.previousClose().multiply(rate)));
            } else {
                withoutPreviousClose
                        .computeIfAbsent(quoteDay, d -> new HashSet<>())
                        .add(quote.instrumentId());
            }
        }
        withoutPreviousClose.forEach((quoteDay, ids) -> closesBefore(ids, quoteDay)
                .forEach((id, close) -> toEur(close.close(), close.currency(), close.date())
                        .ifPresent(price -> prices.put(id, price))));
        return prices;
    }

    /**
     * The ECB rates of {@code currencies} needed to convert amounts dated from {@code from} to {@code to}: the rates in
     * the range plus, per currency, the last one before it. Two queries per currency at most, whatever the number of
     * amounts converted afterwards.
     */
    public EurRates eurRates(Collection<String> currencies, LocalDate from, LocalDate to) {
        Set<String> foreign =
                currencies.stream().filter(c -> !BASE_CURRENCY.equals(c)).collect(Collectors.toSet());
        Map<String, NavigableMap<LocalDate, BigDecimal>> rates = new HashMap<>();
        if (foreign.isEmpty() || to.isBefore(from)) {
            return new EurRates(rates);
        }
        for (FxRate rate : fxRates.findByCurrencyInAndRateDateBetween(foreign, from, to)) {
            rates.computeIfAbsent(rate.getCurrency(), c -> new TreeMap<>()).put(rate.getRateDate(), rate.getRate());
        }
        for (String currency : foreign) {
            NavigableMap<LocalDate, BigDecimal> byDate = rates.computeIfAbsent(currency, c -> new TreeMap<>());
            if (!byDate.containsKey(from)) {
                fxRates.findFirstByCurrencyAndRateDateLessThanEqualOrderByRateDateDesc(currency, from)
                        .ifPresent(r -> byDate.put(r.getRateDate(), r.getRate()));
            }
        }
        return new EurRates(rates);
    }

    /**
     * The daily closes of {@code instrumentIds} that can value a position at the end of any day from {@code from} to
     * {@code to} (see {@link DailyCloses}), with the FX rates they need. A few queries in all.
     */
    public DailyCloses dailyCloses(Collection<Long> instrumentIds, LocalDate from, LocalDate to) {
        Map<Long, NavigableMap<LocalDate, InstrumentPriceDaily>> closes = new HashMap<>();
        if (instrumentIds.isEmpty() || to.isBefore(from)) {
            return new DailyCloses(closes, new EurRates(Map.of()));
        }
        LocalDate oldest = from.minusDays(DailyCloses.MAX_AGE_DAYS);
        List<InstrumentPriceDaily> rows =
                dailyPrices.findByInstrumentIdInAndPriceDateBetween(instrumentIds, oldest, to);
        for (InstrumentPriceDaily row : rows) {
            closes.computeIfAbsent(row.getInstrumentId(), id -> new TreeMap<>()).put(row.getPriceDate(), row);
        }
        Set<String> currencies =
                rows.stream().map(InstrumentPriceDaily::getCurrency).collect(Collectors.toSet());
        return new DailyCloses(closes, eurRates(currencies, oldest, to));
    }
}
