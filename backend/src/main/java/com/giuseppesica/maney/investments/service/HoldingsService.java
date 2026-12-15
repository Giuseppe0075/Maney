package com.giuseppesica.maney.investments.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.investments.dto.HoldingsResponse;
import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.model.TradeRepository;
import com.giuseppesica.maney.investments.service.PositionCalculator.Position;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.service.InstrumentService;
import com.giuseppesica.maney.marketdata.service.InstrumentTax;
import com.giuseppesica.maney.marketdata.service.LatestPrice;
import com.giuseppesica.maney.marketdata.service.PriceService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The user's positions (weighted average cost) valued at the latest quotes, in EUR, with the tax estimated at the user's
 * own rate and treatment of each instrument (docs/shared-instruments.md).
 */
@Service
@Transactional(readOnly = true)
public class HoldingsService {

    /** ECB reference rates are dated in Central European Time. */
    static final ZoneId RATE_ZONE = ZoneId.of("Europe/Rome");

    private final TradeRepository trades;
    private final PriceService priceService;
    private final InstrumentService instrumentService;

    public HoldingsService(TradeRepository trades, PriceService priceService, InstrumentService instrumentService) {
        this.trades = trades;
        this.priceService = priceService;
        this.instrumentService = instrumentService;
    }

    /** Open positions, plus closed ones (nothing held) if {@code includeClosed}; open first, then by name. */
    public HoldingsResponse holdings(Long userId, boolean includeClosed) {
        return holdings(userId, includeClosed, null);
    }

    /**
     * Like {@link #holdings(Long, boolean)}, valued at {@code quotes} (by instrument id) instead of reading them, so a
     * caller that also uses the quotes sees the same ones even if a refresh commits meanwhile. Null reads them.
     */
    public HoldingsResponse holdings(Long userId, boolean includeClosed, Map<Long, LatestPrice> quotes) {
        Map<Long, Instrument> instruments = new LinkedHashMap<>();
        Map<Long, Position> positions = new LinkedHashMap<>();
        for (Trade trade : trades.findAllByUserId(userId)) {
            Instrument instrument = trade.getInstrument();
            instruments.putIfAbsent(instrument.getId(), instrument);
            positions.put(
                    instrument.getId(),
                    positions.getOrDefault(instrument.getId(), Position.EMPTY).apply(TradeService.movement(trade)));
        }
        // The realized gain total covers every position, closed ones included even when they are not listed.
        BigDecimal realizedGain = positions.values().stream()
                .map(p -> Rounding.money(p.realizedGain()))
                .reduce(Rounding.money(ZERO), BigDecimal::add);
        positions.values().removeIf(p -> !includeClosed && !p.isOpen());
        Map<Long, LatestPrice> prices = quotes != null ? quotes : priceService.latest(positions.keySet());

        Map<Long, BigDecimal> previousPrices = priceService.previousCloseEurPrices(prices, RATE_ZONE);
        Map<Long, InstrumentTax> taxes = instrumentService.taxes(userId, positions.keySet(), instruments);

        List<Valued> valued = new ArrayList<>();
        positions.forEach((id, position) -> valued.add(
                value(instruments.get(id), taxes.get(id), position, prices.get(id), previousPrices.get(id))));
        CapitalGainsTax.Estimate tax = estimateTax(valued);
        for (int i = 0; i < valued.size(); i++) {
            valued.set(i, valued.get(i).withTax(tax.taxes().get(i)));
        }
        valued.sort(Comparator.comparing((Valued v) -> !v.position().isOpen())
                .thenComparing(v -> v.instrument().getName(), String.CASE_INSENSITIVE_ORDER));

        BigDecimal totalValue = sum(valued, Valued::marketValue);
        List<HoldingsResponse.Position> rows = valued.stream()
                .map(v -> v.toResponse(Rounding.percent(v.marketValue(), totalValue)))
                .toList();
        Instant lastQuoteAt = valued.stream()
                .map(v -> v.quote() == null ? null : v.quote().quotedAt())
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
        return new HoldingsResponse(
                PriceService.BASE_CURRENCY, lastQuoteAt, false, totals(valued, totalValue, realizedGain, tax), rows);
    }

    /**
     * The tax if every position with a value were sold today, by the Italian rules of {@link CapitalGainsTax}: one
     * amount per position in {@code valued}'s order, null for the positions without a value (their gain is unknown, so
     * they are left out of the pool of losses too).
     */
    private static CapitalGainsTax.Estimate estimateTax(List<Valued> valued) {
        List<CapitalGainsTax.Gain> gains = valued.stream()
                .filter(v -> v.unrealizedGain() != null)
                .map(v -> new CapitalGainsTax.Gain(
                        v.unrealizedGain(), v.tax().rate(), v.tax().treatment()))
                .toList();
        CapitalGainsTax.Estimate estimate = CapitalGainsTax.estimate(gains);
        List<BigDecimal> taxes = new ArrayList<>();
        int next = 0;
        for (Valued v : valued) {
            taxes.add(v.unrealizedGain() == null ? null : estimate.taxes().get(next++));
        }
        return new CapitalGainsTax.Estimate(taxes, estimate.offsettableLosses(), estimate.lossTaxCredit());
    }

    /**
     * Values a position at its quote, without the tax (set afterwards for all positions together). The day change is
     * today's value minus the value at {@code previousPrice}, the EUR price per unit at the previous close (see
     * {@link PriceService#previousCloseEurPrices}; null: no day change).
     */
    private Valued value(
            Instrument instrument, InstrumentTax tax, Position position, LatestPrice quote, BigDecimal previousPrice) {
        if (!position.isOpen()) {
            // Nothing held is worth nothing, whatever the price.
            return new Valued(instrument, tax, position, quote, null, ZERO, ZERO, ZERO, ZERO, ZERO, null);
        }
        LocalDate quoteDay =
                quote == null ? null : quote.quotedAt().atZone(RATE_ZONE).toLocalDate();
        BigDecimal eurPerUnit = quote == null
                ? null
                : priceService.toEur(BigDecimal.ONE, quote.currency(), quoteDay).orElse(null);
        if (eurPerUnit == null) {
            return new Valued(instrument, tax, position, quote, null, null, null, null, null, null, null);
        }
        BigDecimal price = quote.price().multiply(eurPerUnit);
        BigDecimal marketValue = Rounding.money(position.quantity().multiply(price));
        BigDecimal gain = marketValue.subtract(Rounding.money(position.cost()));
        BigDecimal dayChange = previousPrice == null
                ? null
                : marketValue.subtract(Rounding.money(position.quantity().multiply(previousPrice)));
        return new Valued(
                instrument, tax, position, quote, price, marketValue, gain, null, null, dayChange, previousPrice);
    }

    private static HoldingsResponse.Totals totals(
            List<Valued> valued, BigDecimal marketValue, BigDecimal realizedGain, CapitalGainsTax.Estimate tax) {
        BigDecimal valuedCost =
                sumAll(valued.stream().filter(v -> v.marketValue() != null).toList(), Valued::costBasis);
        BigDecimal unvaluedCost =
                sumAll(valued.stream().filter(v -> v.marketValue() == null).toList(), Valued::costBasis);
        int missingPrices =
                (int) valued.stream().filter(v -> v.marketValue() == null).count();
        BigDecimal gain = sum(valued, Valued::unrealizedGain);
        return new HoldingsResponse.Totals(
                valuedCost,
                marketValue,
                gain,
                Rounding.percent(gain, valuedCost),
                sum(valued, Valued::estimatedTax),
                sum(valued, Valued::netGain),
                sum(valued, Valued::dayChange),
                realizedGain,
                tax.offsettableLosses(),
                tax.lossTaxCredit(),
                unvaluedCost,
                missingPrices);
    }

    /** Sum of the non-null values, or null when every value is null. */
    private static BigDecimal sum(List<Valued> valued, Function<Valued, BigDecimal> field) {
        return valued.stream()
                .map(field)
                .filter(Objects::nonNull)
                .reduce(BigDecimal::add)
                .orElse(null);
    }

    private static BigDecimal sumAll(List<Valued> valued, Function<Valued, BigDecimal> field) {
        return Rounding.money(valued.stream().map(field).reduce(ZERO, BigDecimal::add));
    }

    /**
     * A position with its value. Money fields are already rounded to cents, so rows add up to the totals; {@code price}
     * and {@code previousPrice} (EUR per unit, at the quote and at its previous close) are not rounded. Null fields mean
     * no quote or no FX rate (or no previous close, for {@code previousPrice} and {@code dayChange}).
     */
    private record Valued(
            Instrument instrument,
            InstrumentTax tax,
            Position position,
            LatestPrice quote,
            BigDecimal price,
            BigDecimal marketValue,
            BigDecimal unrealizedGain,
            BigDecimal estimatedTax,
            BigDecimal netGain,
            BigDecimal dayChange,
            BigDecimal previousPrice) {

        BigDecimal costBasis() {
            return Rounding.money(position.cost());
        }

        /** With the estimated tax (null without a value) and the net gain that follows. */
        Valued withTax(BigDecimal estimated) {
            BigDecimal net = unrealizedGain == null || estimated == null ? null : unrealizedGain.subtract(estimated);
            return new Valued(
                    instrument,
                    tax,
                    position,
                    quote,
                    price,
                    marketValue,
                    unrealizedGain,
                    estimated,
                    net,
                    dayChange,
                    previousPrice);
        }

        HoldingsResponse.Position toResponse(BigDecimal weightPct) {
            // The change of the EUR price per unit, so it matches dayChange (for EUR quotes, the quote's own change).
            BigDecimal dayChangePct = previousPrice == null || marketValue == null
                    ? null
                    : Rounding.percent(price.subtract(previousPrice), previousPrice);
            return new HoldingsResponse.Position(
                    instrument.getId(),
                    instrument.getName(),
                    instrument.getIsin(),
                    instrument.getSymbol(),
                    instrument.getAssetClass(),
                    tax.treatment(),
                    Rounding.quantity(position.quantity()),
                    Rounding.price(position.averageCost()),
                    costBasis(),
                    quote == null ? null : Rounding.price(quote.price()),
                    quote == null ? null : quote.currency(),
                    quote == null ? null : quote.quotedAt(),
                    Rounding.price(price),
                    marketValue,
                    unrealizedGain,
                    Rounding.percent(unrealizedGain, costBasis()),
                    estimatedTax,
                    netGain,
                    dayChange,
                    dayChangePct,
                    Rounding.money(position.realizedGain()),
                    Rounding.money(position.realizedTaxes()),
                    weightPct);
        }
    }
}
