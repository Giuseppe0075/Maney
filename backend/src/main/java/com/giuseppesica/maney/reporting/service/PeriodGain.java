package com.giuseppesica.maney.reporting.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.reporting.service.Valuation.TradeEvent;
import java.math.BigDecimal;

/**
 * What a period earned: the value at its end minus the value at its start, leaving out the money put in or taken out by
 * the trades in between. {@code returnOnInvested} is that gain over the money put in (start value plus buys), a
 * fraction with the gain's sign; null when nothing was put in. Both are null when either value is unknown.
 */
record PeriodGain(BigDecimal gain, BigDecimal returnOnInvested) {

    /** The trades' money since the start of a period: {@code bought} with fees, {@code sold} net of fees and taxes. */
    record Flows(BigDecimal bought, BigDecimal sold) {

        static final Flows NONE = new Flows(ZERO, ZERO);

        Flows plus(TradeEvent trade) {
            return new Flows(bought.add(trade.inflow()), sold.add(trade.outflow()));
        }

        /** Put in minus taken out. */
        BigDecimal net() {
            return ReportRounding.money(bought.subtract(sold));
        }
    }

    static PeriodGain of(BigDecimal startValue, BigDecimal endValue, Flows flows) {
        if (startValue == null || endValue == null) {
            return new PeriodGain(null, null);
        }
        BigDecimal gain = endValue.subtract(startValue).subtract(flows.net());
        return new PeriodGain(gain, ReportRounding.ratio(gain, startValue.add(flows.bought())));
    }
}
