package com.giuseppesica.maney.investments.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.investments.dto.HoldingsResponse;
import com.giuseppesica.maney.investments.model.Trade;
import com.giuseppesica.maney.investments.model.TradeRepository;
import com.giuseppesica.maney.investments.service.PositionCalculator.Position;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.service.LatestPrice;
import com.giuseppesica.maney.marketdata.service.PriceService;
import java.math.BigDecimal;
import java.time.Instant;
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

/** The user's positions (weighted average cost) valued at the latest quotes, in EUR. */
@Service
@Transactional(readOnly = true)
public class HoldingsService {

    /** ECB reference rates are dated in Central European Time. */
    static final ZoneId RATE_ZONE = ZoneId.of("Europe/Rome");

    private final TradeRepository trades;
    private final PriceService priceService;

    public HoldingsService(TradeRepository trades, PriceService priceService) {
        this.trades = trades;
        this.priceService = priceService;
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

        List<Valued> valued = new ArrayList<>();
        positions.forEach((id, position) -> valued.add(value(instruments.get(id), position, prices.get(id))));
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
                PriceService.BASE_CURRENCY, lastQuoteAt, false, totals(valued, totalValue, realizedGain), rows);
    }

    private Valued value(Instrument instrument, Position position, LatestPrice quote) {
        if (!position.isOpen()) {
            // Nothing held is worth nothing, whatever the price.
            return new Valued(instrument, position, quote, null, ZERO, ZERO, ZERO, ZERO, ZERO);
        }
        BigDecimal eurPerUnit = quote == null
                ? null
                : priceService
                        .toEur(
                                BigDecimal.ONE,
                                quote.currency(),
                                quote.quotedAt().atZone(RATE_ZONE).toLocalDate())
                        .orElse(null);
        if (eurPerUnit == null) {
            return new Valued(instrument, position, quote, null, null, null, null, null, null);
        }
        BigDecimal price = quote.price().multiply(eurPerUnit);
        BigDecimal marketValue = Rounding.money(position.quantity().multiply(price));
        BigDecimal gain = marketValue.subtract(Rounding.money(position.cost()));
        BigDecimal tax = Rounding.money(gain.max(ZERO).multiply(instrument.getTaxRate()));
        BigDecimal dayChange = quote.previousClose() == null
                ? null
                : Rounding.money(position.quantity()
                        .multiply(quote.price().subtract(quote.previousClose()))
                        .multiply(eurPerUnit));
        return new Valued(instrument, position, quote, price, marketValue, gain, tax, gain.subtract(tax), dayChange);
    }

    private static HoldingsResponse.Totals totals(
            List<Valued> valued, BigDecimal marketValue, BigDecimal realizedGain) {
        BigDecimal valuedCost = valued.stream()
                .filter(v -> v.marketValue() != null)
                .map(Valued::costBasis)
                .reduce(ZERO, BigDecimal::add);
        BigDecimal gain = sum(valued, Valued::unrealizedGain);
        return new HoldingsResponse.Totals(
                sumAll(valued, Valued::costBasis),
                marketValue,
                gain,
                Rounding.percent(gain, valuedCost),
                sum(valued, Valued::estimatedTax),
                sum(valued, Valued::netGain),
                sum(valued, Valued::dayChange),
                realizedGain);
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
     * (EUR per unit) is not rounded. Null fields mean no quote or no FX rate.
     */
    private record Valued(
            Instrument instrument,
            Position position,
            LatestPrice quote,
            BigDecimal price,
            BigDecimal marketValue,
            BigDecimal unrealizedGain,
            BigDecimal estimatedTax,
            BigDecimal netGain,
            BigDecimal dayChange) {

        BigDecimal costBasis() {
            return Rounding.money(position.cost());
        }

        HoldingsResponse.Position toResponse(BigDecimal weightPct) {
            BigDecimal dayChangePct = quote == null || quote.previousClose() == null || marketValue == null
                    ? null
                    : Rounding.percent(quote.price().subtract(quote.previousClose()), quote.previousClose());
            return new HoldingsResponse.Position(
                    instrument.getId(),
                    instrument.getName(),
                    instrument.getIsin(),
                    instrument.getSymbol(),
                    instrument.getAssetClass(),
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
