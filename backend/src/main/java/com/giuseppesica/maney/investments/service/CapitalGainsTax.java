package com.giuseppesica.maney.investments.service;

import static java.math.BigDecimal.ZERO;

import com.giuseppesica.maney.marketdata.model.TaxTreatment;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Italian tax on a set of gains realized together, for an individual (docs/phase-3-investments.md, "Estimated tax"):
 * <ul>
 *   <li>a gain on a {@link TaxTreatment#FUND} is taxed alone at its rate: no loss offsets it;</li>
 *   <li>every loss (of a FUND or an OTHER) goes into one pool L, and the gains on {@link TaxTreatment#OTHER} (total G)
 *       are taxed on their part left after L: each at {@code gain × rate × max(0, G − L) / G};</li>
 *   <li>a loss is taxed 0; what L leaves over, {@code max(0, L − G)}, could offset future OTHER gains.</li>
 * </ul>
 * Losses realized in the past (the "zainetto fiscale") are not known here and do not enter the pool. Pure, so it is
 * unit tested on its own.
 */
public final class CapitalGainsTax {

    /** The rate of redditi diversi: what leftover losses could save at most. */
    public static final BigDecimal LOSS_CREDIT_RATE = new BigDecimal("0.26");

    private static final MathContext PRECISION = new MathContext(20, RoundingMode.HALF_EVEN);

    private CapitalGainsTax() {}

    /** A gain (negative for a loss) in EUR with the instrument's rate (a fraction) and treatment. */
    public record Gain(BigDecimal gain, BigDecimal taxRate, TaxTreatment treatment) {}

    /**
     * {@code taxes} in the order of the gains, each in cents and ≥ 0; the OTHER ones are rounded together so they add up
     * to their exact total rounded to cents. {@code offsettableLosses} (losses no gain absorbs) and
     * {@code lossTaxCredit} (those at {@link #LOSS_CREDIT_RATE}) are in cents and ≥ 0.
     */
    public record Estimate(List<BigDecimal> taxes, BigDecimal offsettableLosses, BigDecimal lossTaxCredit) {}

    public static Estimate estimate(List<Gain> gains) {
        BigDecimal losses = ZERO;
        BigDecimal otherGains = ZERO;
        for (Gain g : gains) {
            if (g.gain().signum() < 0) {
                losses = losses.add(g.gain().negate());
            } else if (g.treatment() == TaxTreatment.OTHER) {
                otherGains = otherGains.add(g.gain());
            }
        }
        BigDecimal taxable = otherGains.subtract(losses).max(ZERO);

        List<BigDecimal> taxes = new ArrayList<>();
        List<Integer> otherIndexes = new ArrayList<>();
        List<BigDecimal> otherExact = new ArrayList<>();
        for (int i = 0; i < gains.size(); i++) {
            Gain g = gains.get(i);
            if (g.gain().signum() <= 0) {
                taxes.add(money(ZERO));
            } else if (g.treatment() == TaxTreatment.FUND) {
                taxes.add(money(g.gain().multiply(g.taxRate())));
            } else {
                taxes.add(null);
                otherIndexes.add(i);
                otherExact.add(g.gain().multiply(g.taxRate()).multiply(taxable).divide(otherGains, PRECISION));
            }
        }
        List<BigDecimal> otherTaxes = roundTogether(otherExact);
        for (int k = 0; k < otherIndexes.size(); k++) {
            taxes.set(otherIndexes.get(k), otherTaxes.get(k));
        }

        BigDecimal leftover = money(losses.subtract(otherGains).max(ZERO));
        return new Estimate(List.copyOf(taxes), leftover, money(leftover.multiply(LOSS_CREDIT_RATE)));
    }

    /**
     * Non-negative amounts rounded to cents so that they add up to their exact sum rounded to cents: each is rounded
     * down, then the missing cents go to the largest remainders (the earliest on a tie).
     */
    static List<BigDecimal> roundTogether(List<BigDecimal> exact) {
        List<BigDecimal> rounded = new ArrayList<>();
        BigDecimal floorSum = ZERO;
        for (BigDecimal amount : exact) {
            BigDecimal down = amount.setScale(2, RoundingMode.DOWN);
            rounded.add(down);
            floorSum = floorSum.add(down);
        }
        BigDecimal target = money(exact.stream().reduce(ZERO, BigDecimal::add));
        int missingCents = target.subtract(floorSum).movePointRight(2).intValueExact();
        List<Integer> byRemainder = new ArrayList<>();
        for (int i = 0; i < exact.size(); i++) {
            byRemainder.add(i);
        }
        byRemainder.sort(Comparator.comparing((Integer i) -> exact.get(i).subtract(rounded.get(i)))
                .reversed()
                .thenComparing(Comparator.naturalOrder()));
        for (int k = 0; k < missingCents; k++) {
            int i = byRemainder.get(k);
            rounded.set(i, rounded.get(i).add(new BigDecimal("0.01")));
        }
        return rounded;
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_EVEN);
    }
}
