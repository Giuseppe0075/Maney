package com.giuseppesica.maney.reporting.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.investments.dto.HoldingsResponse;
import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.model.TradeRepository;
import com.giuseppesica.maney.investments.service.HoldingsService;
import com.giuseppesica.maney.marketdata.service.LatestPrice;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.reporting.dto.PerformanceResponse;
import com.giuseppesica.maney.reporting.dto.PerformanceResponse.InstrumentPerformance;
import com.giuseppesica.maney.reporting.dto.PerformanceResponse.Period;
import com.giuseppesica.maney.reporting.service.Valuation.TradeEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Investment performance per instrument and in total (docs/phase-4-reporting.md, {@code GET /reports/performance}):
 * period gain (Modified Dietz), time-weighted return and XIRR for 1D, 1W, 1M, YTD, 1Y and since the first trade, plus
 * the gains since inception. End values and inception figures come from {@link HoldingsService}, so they match
 * {@code /holdings}.
 */
@Service
@Transactional(readOnly = true)
public class PerformanceService {

    static final int XIRR_MIN_DAYS = 30;
    static final List<String> PERIODS = List.of("1D", "1W", "1M", "YTD", "1Y", "ALL");

    private final TradeRepository trades;
    private final HoldingsService holdingsService;
    private final PriceService priceService;
    private final Clock clock;

    public PerformanceService(
            TradeRepository trades, HoldingsService holdingsService, PriceService priceService, Clock clock) {
        this.trades = trades;
        this.holdingsService = holdingsService;
        this.priceService = priceService;
        this.clock = clock;
    }

    public PerformanceResponse performance(Long userId) {
        LocalDate asOf = LocalDate.ofInstant(clock.instant(), Valuation.RATE_ZONE);
        List<Trade> userTrades = trades.findAllByUserId(userId);
        LocalDate firstTrade = userTrades.isEmpty()
                ? asOf
                : userTrades.getFirst().getTransaction().getOccurredOn();
        Map<String, LocalDate> starts = new LinkedHashMap<>();
        starts.put("1D", previousWeekday(asOf));
        starts.put("1W", asOf.minusDays(7));
        starts.put("1M", asOf.minusMonths(1));
        starts.put("YTD", LocalDate.of(asOf.getYear() - 1, 12, 31));
        starts.put("1Y", asOf.minusYears(1));
        starts.put("ALL", userTrades.isEmpty() ? asOf : firstTrade.minusDays(1));
        LocalDate earliest =
                starts.values().stream().min(Comparator.naturalOrder()).orElseThrow();

        // One read of the quotes for both the end values (holdings) and the 1D start (previous closes), so a refresh
        // committing meanwhile cannot mix two quotes of the same instrument.
        Set<Long> instrumentIds =
                userTrades.stream().map(t -> t.getInstrument().getId()).collect(Collectors.toSet());
        Map<Long, LatestPrice> quotes = priceService.latest(instrumentIds);
        Valuation valuation = Valuation.load(userTrades, priceService, earliest, asOf, quotes);
        HoldingsResponse holdings = holdingsService.holdings(userId, true, quotes);

        List<InstrumentPerformance> rows = new ArrayList<>();
        Map<Long, BigDecimal> fees = new LinkedHashMap<>();
        List<Long> valuedIds = new ArrayList<>();
        Map<Long, BigDecimal> endValues = new LinkedHashMap<>();
        for (HoldingsResponse.Position position : holdings.positions()) {
            Long id = position.instrumentId();
            BigDecimal endValue = position.marketValue();
            endValues.put(id, endValue);
            if (endValue != null) {
                valuedIds.add(id);
            }
            Map<String, Period> periods = new LinkedHashMap<>();
            for (Map.Entry<String, LocalDate> start : starts.entrySet()) {
                LocalDate from = start.getKey().equals("ALL")
                        ? valuation.firstTradeDate(id).minusDays(1)
                        : start.getValue();
                periods.put(
                        start.getKey(),
                        period(
                                valuation,
                                List.of(id),
                                Collections.singletonMap(id, endValue),
                                start.getKey(),
                                from,
                                asOf));
            }
            fees.put(id, fees(valuation, id));
            BigDecimal grossGain = position.unrealizedGain() == null
                    ? null
                    : position.unrealizedGain().add(position.realizedGain());
            rows.add(new InstrumentPerformance(
                    id,
                    position.name(),
                    position.isin(),
                    position.quantity().signum() > 0,
                    periods,
                    grossGain,
                    netGain(grossGain, position.estimatedTax(), position.realizedTaxes()),
                    position.realizedGain(),
                    position.realizedTaxes(),
                    position.estimatedTax(),
                    fees.get(id)));
        }

        // The totals cover the instruments that have a value today.
        Map<Long, BigDecimal> valuedEnds = new LinkedHashMap<>();
        valuedIds.forEach(id -> valuedEnds.put(id, endValues.get(id)));
        Map<String, Period> totalPeriods = new LinkedHashMap<>();
        starts.forEach((key, from) -> totalPeriods.put(key, period(valuation, valuedIds, valuedEnds, key, from, asOf)));
        List<HoldingsResponse.Position> valued = holdings.positions().stream()
                .filter(p -> p.marketValue() != null)
                .toList();
        BigDecimal unrealized = sum(valued, HoldingsResponse.Position::unrealizedGain);
        BigDecimal realizedGain = sum(valued, HoldingsResponse.Position::realizedGain);
        BigDecimal realizedTaxes = sum(valued, HoldingsResponse.Position::realizedTaxes);
        BigDecimal estimatedTax = sum(valued, HoldingsResponse.Position::estimatedTax);
        BigDecimal grossGain = unrealized.add(realizedGain);
        PerformanceResponse.Total total = new PerformanceResponse.Total(
                totalPeriods,
                grossGain,
                netGain(grossGain, estimatedTax, realizedTaxes),
                realizedGain,
                realizedTaxes,
                estimatedTax,
                ReportRounding.money(valuedIds.stream().map(fees::get).reduce(ZERO, BigDecimal::add)),
                holdings.totals().offsettableLosses(),
                holdings.totals().lossTaxCredit());
        return new PerformanceResponse(asOf, PriceService.BASE_CURRENCY, false, total, rows);
    }

    /**
     * One period of a set of instruments: valued at the end of {@code from} and at {@code endValues} (today's quotes),
     * with the trades dated in (from, asOf] as flows. A null end value makes every gain null.
     */
    private static Period period(
            Valuation valuation,
            List<Long> ids,
            Map<Long, BigDecimal> endValues,
            String key,
            LocalDate from,
            LocalDate asOf) {
        BigDecimal startValue = ZERO.setScale(2);
        BigDecimal endValue = ZERO.setScale(2);
        boolean endKnown = true;
        List<TradeEvent> flows = new ArrayList<>();
        TreeSet<LocalDate> tradeDates = new TreeSet<>();
        for (Long id : ids) {
            BigDecimal start = startValue(valuation, id, key, from);
            startValue = start == null || startValue == null ? null : startValue.add(start);
            BigDecimal end = endValues.get(id);
            if (end == null) {
                endKnown = false;
            } else {
                endValue = endValue.add(end);
            }
            for (TradeEvent t : valuation.trades(id)) {
                if (t.date().isAfter(from) && !t.date().isAfter(asOf)) {
                    flows.add(t);
                    tradeDates.add(t.date());
                }
            }
        }
        if (!endKnown) {
            endValue = null;
        }
        PeriodGain.Flows total = PeriodGain.Flows.NONE;
        for (TradeEvent t : flows) {
            total = total.plus(t);
        }
        PeriodGain result = PeriodGain.of(startValue, endValue, total);

        List<DatedAmount> dietzFlows = flows.stream()
                .map(t -> new DatedAmount(t.date(), t.inflow().subtract(t.outflow())))
                .toList();
        BigDecimal gainPct = ReportRounding.fraction(
                ModifiedDietz.rate(from, asOf, startValue, endValue, dietzFlows).orElse(null));

        BigDecimal twr = endValue == null || startValue == null
                ? null
                : ReportRounding.fraction(
                        TimeWeightedReturn.of(subPeriods(valuation, ids, flows, tradeDates, startValue, endValue))
                                .orElse(null));

        BigDecimal xirr = null;
        if (endValue != null && startValue != null && ChronoUnit.DAYS.between(from, asOf) >= XIRR_MIN_DAYS) {
            List<DatedAmount> cashFlows = new ArrayList<>();
            cashFlows.add(new DatedAmount(from, startValue.negate()));
            for (TradeEvent t : flows) {
                cashFlows.add(new DatedAmount(t.date(), t.outflow().subtract(t.inflow())));
            }
            cashFlows.add(new DatedAmount(asOf, endValue));
            xirr = ReportRounding.fraction(Xirr.rate(cashFlows).orElse(null));
        }
        return new Period(
                from, startValue, endValue, total.net(), result.gain(), result.returnOnInvested(), gainPct, twr, xirr);
    }

    /**
     * The sub-periods of the time-weighted return. Each trade date gives two: from the previous boundary to just before
     * the day's trades, with what was held until then, and the trades themselves, whose only effect on the return is
     * their fees and taxes. The last one runs from the last trades to today. Money put in must never count in the
     * growth that came before it, however long ago the previous trade was.
     */
    private static List<TimeWeightedReturn.SubPeriod> subPeriods(
            Valuation valuation,
            List<Long> ids,
            List<TradeEvent> flows,
            TreeSet<LocalDate> tradeDates,
            BigDecimal startValue,
            BigDecimal endValue) {
        List<TimeWeightedReturn.SubPeriod> subPeriods = new ArrayList<>();
        BigDecimal previous = startValue;
        for (LocalDate date : tradeDates) {
            BigDecimal inflow = ZERO;
            BigDecimal outflow = ZERO;
            for (TradeEvent t : flows) {
                if (t.date().equals(date)) {
                    inflow = inflow.add(t.inflow());
                    outflow = outflow.add(t.outflow());
                }
            }
            BigDecimal before = total(ids, id -> valuation.valueBeforeTrades(id, date));
            BigDecimal after = total(ids, id -> valuation.valueAtBoundary(id, date));
            subPeriods.add(new TimeWeightedReturn.SubPeriod(previous, ZERO, before, ZERO));
            subPeriods.add(new TimeWeightedReturn.SubPeriod(before, inflow, after, outflow));
            previous = after;
        }
        subPeriods.add(new TimeWeightedReturn.SubPeriod(previous, ZERO, endValue, ZERO));
        return subPeriods;
    }

    /** The instruments' values added up; null if any has none. */
    private static BigDecimal total(List<Long> ids, Function<Long, Valuation.Valued> valueOf) {
        BigDecimal total = ZERO.setScale(2);
        for (Long id : ids) {
            BigDecimal value = valueOf.apply(id).value();
            if (value == null) {
                return null;
            }
            total = total.add(value);
        }
        return total;
    }

    /**
     * The value at the end of {@code from} by the valuation rules; for 1D, at the previous close of the latest quote
     * when it has one, so that the 1D gain is the day change of {@code /holdings}.
     */
    private static BigDecimal startValue(Valuation valuation, Long id, String key, LocalDate from) {
        if (key.equals("1D")) {
            BigDecimal atPreviousClose = valuation.valueAtPreviousClose(id, from);
            if (atPreviousClose != null) {
                return atPreviousClose;
            }
        }
        return valuation.valueAt(id, from).value();
    }

    /** The fees of every trade of the instrument, from the first. */
    private static BigDecimal fees(Valuation valuation, Long id) {
        return ReportRounding.money(
                valuation.trades(id).stream().map(t -> t.movement().fees()).reduce(ZERO, BigDecimal::add));
    }

    /** The weekday before {@code date}: the day of the previous close. */
    static LocalDate previousWeekday(LocalDate date) {
        LocalDate day = date.minusDays(1);
        while (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            day = day.minusDays(1);
        }
        return day;
    }

    private static BigDecimal netGain(BigDecimal grossGain, BigDecimal estimatedTax, BigDecimal realizedTaxes) {
        return grossGain == null || estimatedTax == null
                ? null
                : grossGain.subtract(estimatedTax).subtract(realizedTaxes);
    }

    private static BigDecimal sum(
            List<HoldingsResponse.Position> positions, Function<HoldingsResponse.Position, BigDecimal> field) {
        return ReportRounding.money(
                positions.stream().map(field).filter(Objects::nonNull).reduce(ZERO, BigDecimal::add));
    }
}
