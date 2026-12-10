package com.giuseppesica.maney.investments.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.investments.model.TradeSide;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;
import java.util.OptionalInt;

/**
 * Weighted average cost (Italian "costo medio ponderato") of one instrument, walking its trades in the order they
 * apply (date, then id). A buy adds its amount plus fees to the cost; a sell takes out the average cost of the
 * quantity sold and realizes the difference with its net proceeds (amount minus fees).
 *
 * <p>The cost taken out by a partial sell is {@code cost × sold / held}, rounded to 4 decimals (the scale money is
 * stored with); selling everything takes out exactly the remaining cost, so a closed position has a cost of zero.
 */
public final class PositionCalculator {

    static final int COST_SCALE = 4;
    private static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    private PositionCalculator() {}

    /** One trade as the calculator sees it; amounts in EUR. */
    public record Movement(TradeSide side, BigDecimal quantity, BigDecimal amount, BigDecimal fees, BigDecimal taxes) {}

    /**
     * What is held after some trades: {@code cost} is the cost basis of {@code quantity}; {@code realizedGain} is the
     * gain of the sells, before the taxes the broker withheld ({@code realizedTaxes}).
     */
    public record Position(BigDecimal quantity, BigDecimal cost, BigDecimal realizedGain, BigDecimal realizedTaxes) {

        public static final Position EMPTY = new Position(ZERO, ZERO, ZERO, ZERO);

        public boolean isOpen() {
            return quantity.signum() > 0;
        }

        /** Whether a sell of {@code sold} is covered by what is held. */
        public boolean covers(BigDecimal sold) {
            return quantity.compareTo(sold) >= 0;
        }

        /** Cost per unit, not rounded; null when nothing is held. */
        public BigDecimal averageCost() {
            return isOpen() ? cost.divide(quantity, PRECISION) : null;
        }

        /** The position after {@code m}. A sell must be {@link #covers covered}: check it first. */
        public Position apply(Movement m) {
            if (m.side() == TradeSide.BUY) {
                return new Position(
                        quantity.add(m.quantity()), cost.add(m.amount()).add(m.fees()), realizedGain, realizedTaxes);
            }
            BigDecimal soldCost = m.quantity().compareTo(quantity) == 0
                    ? cost
                    : cost.multiply(m.quantity()).divide(quantity, COST_SCALE, RoundingMode.HALF_EVEN);
            BigDecimal proceeds = m.amount().subtract(m.fees());
            return new Position(
                    quantity.subtract(m.quantity()),
                    cost.subtract(soldCost),
                    realizedGain.add(proceeds).subtract(soldCost),
                    realizedTaxes.add(m.taxes()));
        }
    }

    /** The position after all {@code movements}, which must not oversell (see {@link #firstOversell}). */
    public static Position position(List<Movement> movements) {
        Position position = Position.EMPTY;
        for (Movement m : movements) {
            position = position.apply(m);
        }
        return position;
    }

    /** Index of the first sell that exceeds the quantity held at that point, or empty if none does. */
    public static OptionalInt firstOversell(List<Movement> movements) {
        Position position = Position.EMPTY;
        for (int i = 0; i < movements.size(); i++) {
            Movement m = movements.get(i);
            if (m.side() == TradeSide.SELL && !position.covers(m.quantity())) {
                return OptionalInt.of(i);
            }
            position = position.apply(m);
        }
        return OptionalInt.empty();
    }
}
