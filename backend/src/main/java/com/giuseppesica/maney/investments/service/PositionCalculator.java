package com.giuseppesica.maney.investments.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.investments.model.TradeSide;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Weighted average cost (Italian "costo medio ponderato") of one instrument, walking its trades in the order they
 * apply (date, then id). A buy adds its amount plus fees to the cost; a sell takes out the average cost of the
 * quantity sold and realizes the difference with its net proceeds (amount minus fees).
 *
 * <p>The cost taken out by a partial sell is {@code cost × sold / held}, rounded to 4 decimals (the scale money is
 * stored with); selling everything takes out exactly the remaining cost, so a closed position has a cost of zero.
 *
 * <p>The calculator never fails, so a bad history cannot break the holdings: a sell of more than is held (which the
 * trade rules reject, see {@link #oversells}) sells only what is held, and its whole proceeds beyond that cost are
 * realized. Quantities and costs never go negative.
 */
public final class PositionCalculator {

    static final int COST_SCALE = 4;
    private static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    private PositionCalculator() {}

    /** One trade as the calculator sees it; amounts in EUR. */
    public record Movement(TradeSide side, BigDecimal quantity, BigDecimal amount, BigDecimal fees, BigDecimal taxes) {}

    /** A sell at {@code index} of the history that exceeds the quantity {@code held} just before it. */
    public record Oversold(int index, BigDecimal held) {}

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

        /** The position after {@code m}. A sell beyond what is held sells only what is held (see the class doc). */
        public Position apply(Movement m) {
            if (m.side() == TradeSide.BUY) {
                return new Position(
                        quantity.add(m.quantity()), cost.add(m.amount()).add(m.fees()), realizedGain, realizedTaxes);
            }
            BigDecimal sold = m.quantity().max(ZERO).min(quantity.max(ZERO));
            BigDecimal soldCost;
            if (sold.signum() == 0) {
                soldCost = ZERO;
            } else if (sold.compareTo(quantity) == 0) {
                soldCost = cost;
            } else {
                soldCost = cost.multiply(sold).divide(quantity, COST_SCALE, RoundingMode.HALF_EVEN);
            }
            BigDecimal proceeds = m.amount().subtract(m.fees());
            return new Position(
                    quantity.subtract(sold),
                    cost.subtract(soldCost),
                    realizedGain.add(proceeds).subtract(soldCost),
                    realizedTaxes.add(m.taxes()));
        }
    }

    /** The position after all {@code movements}. */
    public static Position position(List<Movement> movements) {
        Position position = Position.EMPTY;
        for (Movement m : movements) {
            position = position.apply(m);
        }
        return position;
    }

    /** Every sell that exceeds the quantity held at that point, in history order; empty if the history is valid. */
    public static List<Oversold> oversells(List<Movement> movements) {
        List<Oversold> oversold = new ArrayList<>();
        Position position = Position.EMPTY;
        for (int i = 0; i < movements.size(); i++) {
            Movement m = movements.get(i);
            if (m.side() == TradeSide.SELL && !position.covers(m.quantity())) {
                oversold.add(new Oversold(i, position.quantity()));
            }
            position = position.apply(m);
        }
        return oversold;
    }
}
