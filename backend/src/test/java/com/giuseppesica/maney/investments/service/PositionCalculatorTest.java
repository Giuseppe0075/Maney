package com.giuseppesica.maney.investments.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.investments.model.TradeSide;
import com.giuseppesica.maney.investments.service.PositionCalculator.Movement;
import com.giuseppesica.maney.investments.service.PositionCalculator.Oversold;
import com.giuseppesica.maney.investments.service.PositionCalculator.Position;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class PositionCalculatorTest {

    private static Movement buy(String quantity, String amount, String fees) {
        return new Movement(
                TradeSide.BUY, new BigDecimal(quantity), new BigDecimal(amount), new BigDecimal(fees), BigDecimal.ZERO);
    }

    private static Movement sell(String quantity, String amount, String fees, String taxes) {
        return new Movement(
                TradeSide.SELL,
                new BigDecimal(quantity),
                new BigDecimal(amount),
                new BigDecimal(fees),
                new BigDecimal(taxes));
    }

    @Test
    void buyBuySellUsesTheWeightedAverageCost() {
        Position p = PositionCalculator.position(
                List.of(buy("10", "900", "2"), buy("10", "1100", "2"), sell("5", "600", "1", "10")));

        // Cost 2004 for 20 units (average 100.2); selling 5 takes out 501 and realizes 599 - 501.
        assertThat(p.quantity()).isEqualByComparingTo("15");
        assertThat(p.cost()).isEqualByComparingTo("1503");
        assertThat(p.averageCost()).isEqualByComparingTo("100.2");
        assertThat(p.realizedGain()).isEqualByComparingTo("98");
        assertThat(p.realizedTaxes()).isEqualByComparingTo("10");
        assertThat(p.isOpen()).isTrue();
    }

    @Test
    void feesArePartOfTheCost() {
        Position p = PositionCalculator.position(List.of(buy("3", "100", "2.50")));

        assertThat(p.cost()).isEqualByComparingTo("102.50");
        assertThat(p.averageCost()).isEqualByComparingTo("34.166666666666666667");
    }

    @Test
    void sellingEverythingClosesThePositionAndTheNextBuyStartsFresh() {
        Position closed = PositionCalculator.position(List.of(buy("10", "1000", "0"), sell("10", "1200", "0", "52")));

        assertThat(closed.isOpen()).isFalse();
        assertThat(closed.quantity()).isEqualByComparingTo("0");
        assertThat(closed.cost()).isEqualByComparingTo("0");
        assertThat(closed.averageCost()).isNull();
        assertThat(closed.realizedGain()).isEqualByComparingTo("200");

        Position reopened = closed.apply(buy("5", "600", "0"));
        assertThat(reopened.averageCost()).isEqualByComparingTo("120");
        assertThat(reopened.cost()).isEqualByComparingTo("600");
        assertThat(reopened.realizedGain()).isEqualByComparingTo("200");
        assertThat(reopened.realizedTaxes()).isEqualByComparingTo("52");
    }

    @Test
    void partialSellsRoundTheCostTakenOutAndTheLastSellTakesWhatIsLeft() {
        Position p = PositionCalculator.position(List.of(buy("3", "100", "0"), sell("1", "40", "0", "0")));
        assertThat(p.cost()).isEqualTo(new BigDecimal("66.6667"));
        assertThat(p.realizedGain()).isEqualTo(new BigDecimal("6.6667"));

        // 66.6667 / 2 = 33.33335, rounded half-even to 33.3334.
        p = p.apply(sell("1", "40", "0", "0"));
        assertThat(p.cost()).isEqualTo(new BigDecimal("33.3333"));

        p = p.apply(sell("1", "40", "0", "0"));
        assertThat(p.cost()).isEqualByComparingTo("0");
        // The whole cost of 100 has been taken out, so 120 of proceeds realize exactly 20.
        assertThat(p.realizedGain()).isEqualByComparingTo("20");
    }

    @Test
    void fractionalQuantitiesStayExact() {
        Position p =
                PositionCalculator.position(List.of(buy("0.12345678", "10.00", "0"), sell("0.1", "9.00", "0.50", "0")));

        assertThat(p.quantity()).isEqualTo(new BigDecimal("0.02345678"));
        // 10 * 0.1 / 0.12345678 = 8.1000006...: rounded to 4 decimals.
        assertThat(p.cost()).isEqualTo(new BigDecimal("1.9000"));
        assertThat(p.realizedGain()).isEqualTo(new BigDecimal("0.4000"));
    }

    @Test
    void aSellBelowTheCostRealizesALoss() {
        Position p = PositionCalculator.position(List.of(buy("4", "400", "1"), sell("2", "150", "1", "0")));

        assertThat(p.realizedGain()).isEqualByComparingTo("-51.50");
        assertThat(p.cost()).isEqualByComparingTo("200.50");
    }

    @Test
    void findsEverySellThatExceedsWhatIsHeld() {
        // After an oversell the walk goes on with what is left, so every later uncovered sell is reported too.
        assertThat(PositionCalculator.oversells(List.of(
                        buy("5", "500", "0"),
                        sell("3", "300", "0", "0"),
                        sell("3", "300", "0", "0"),
                        sell("1", "100", "0", "0"))))
                .containsExactly(new Oversold(2, new BigDecimal("2")), new Oversold(3, BigDecimal.ZERO));
        assertThat(PositionCalculator.oversells(List.of(sell("1", "100", "0", "0"), buy("5", "500", "0"))))
                .containsExactly(new Oversold(0, BigDecimal.ZERO));
        assertThat(PositionCalculator.oversells(List.of(
                        buy("5", "500", "0"),
                        sell("5", "600", "0", "0"),
                        buy("1", "100", "0"),
                        sell("1", "90", "0", "0"))))
                .isEmpty();
        assertThat(PositionCalculator.oversells(List.of())).isEmpty();
    }

    @Test
    void aBadHistoryNeverGoesNegativeOrFails() {
        // Selling with nothing held: no cost to take out, the proceeds are realized, nothing goes negative.
        Position p = PositionCalculator.position(List.of(sell("2", "100", "1", "0")));
        assertThat(p.quantity()).isEqualByComparingTo("0");
        assertThat(p.cost()).isEqualByComparingTo("0");
        assertThat(p.realizedGain()).isEqualByComparingTo("99");
        assertThat(p.averageCost()).isNull();

        // Selling more than held sells what is held, with all its cost.
        p = PositionCalculator.position(List.of(buy("2", "100", "0"), sell("3", "180", "0", "0")));
        assertThat(p.quantity()).isEqualByComparingTo("0");
        assertThat(p.cost()).isEqualByComparingTo("0");
        assertThat(p.realizedGain()).isEqualByComparingTo("80");

        // A zero-quantity sell changes nothing but the realized proceeds.
        p = PositionCalculator.position(List.of(buy("2", "100", "0"), sell("0", "0", "0", "0")));
        assertThat(p.quantity()).isEqualByComparingTo("2");
        assertThat(p.cost()).isEqualByComparingTo("100");
    }

    @Test
    void sellingExactlyWhatIsHeldIsCovered() {
        Position p = PositionCalculator.position(List.of(buy("1.50000000", "150", "0")));

        assertThat(p.covers(new BigDecimal("1.5"))).isTrue();
        assertThat(p.covers(new BigDecimal("1.50000001"))).isFalse();
    }
}
