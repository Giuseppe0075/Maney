package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Matches bank rows with ledger transactions already on the account: same signed amount, at most {@value #DAYS} days
 * apart. Each transaction matches at most one row and each row at most one transaction; pairs are assigned closest
 * dates first across the whole file (see {@link #closest}).
 *
 * <ul>
 *   <li>A transaction not created by a bank import was probably entered by hand: a possible duplicate.
 *   <li>A transfer created by another account's bank import is the other side of this row: a duplicate.
 *   <li>Anything created by an import into this same account is left to the fingerprint check.
 * </ul>
 */
final class DuplicateFinder {

    static final int DAYS = 3;

    enum Type {
        HAND_ENTERED,
        OTHER_SIDE
    }

    /**
     * One of the account's postings. {@code importedInto} is the account of the bank import that created the
     * transaction, or null if no bank import did.
     */
    record Candidate(Long transactionId, LocalDate date, TransactionKind kind, BigDecimal amount, Long importedInto) {}

    record Match(Long transactionId, Type type) {}

    /** A bank row to match: {@code index} identifies it in the caller's list. */
    record Row(int index, LocalDate date, BigDecimal amount) {}

    private final List<Candidate> candidates;
    private final Long accountId;

    DuplicateFinder(List<Candidate> candidates, Long accountId) {
        this.candidates = candidates;
        this.accountId = accountId;
    }

    /** The match of each row that has one, by row index. */
    Map<Integer, Match> assign(List<Row> rows) {
        List<Candidate> eligible =
                candidates.stream().filter(c -> type(c) != null).toList();
        Map<Integer, Match> result = new HashMap<>();
        closest(rows, eligible, Candidate::date, Candidate::amount, Candidate::transactionId)
                .forEach((index, c) -> result.put(index, new Match(c.transactionId(), type(c))));
        return result;
    }

    private Type type(Candidate c) {
        if (c.kind() == TransactionKind.ADJUSTMENT || c.kind().isTrade()) {
            return null;
        }
        if (c.importedInto() == null) {
            return Type.HAND_ENTERED;
        }
        if (c.kind() == TransactionKind.TRANSFER && !c.importedInto().equals(accountId)) {
            return Type.OTHER_SIDE;
        }
        return null;
    }

    private record Pair<C>(int row, C candidate, long distance, long candidateId) {}

    /**
     * Pairs rows with candidates of the same amount at most {@value #DAYS} days apart, one to one: all possible pairs
     * are taken closest first (then by row index, then candidate id), skipping rows or candidates already paired. So a
     * row with a same-day match never loses it to a row further away.
     */
    static <C> Map<Integer, C> closest(
            List<Row> rows,
            List<C> candidates,
            Function<C, LocalDate> date,
            Function<C, BigDecimal> amount,
            Function<C, Long> id) {
        return closest(rows, candidates, date, amount, id, (row, c) -> true);
    }

    /** As above, considering only the pairs {@code fits} accepts. */
    static <C> Map<Integer, C> closest(
            List<Row> rows,
            List<C> candidates,
            Function<C, LocalDate> date,
            Function<C, BigDecimal> amount,
            Function<C, Long> id,
            BiPredicate<Row, C> fits) {
        Map<BigDecimal, List<C>> byAmount = candidates.stream()
                .collect(Collectors.groupingBy(c -> amount.apply(c).stripTrailingZeros()));
        List<Pair<C>> pairs = new ArrayList<>();
        for (Row row : rows) {
            for (C c : byAmount.getOrDefault(row.amount().stripTrailingZeros(), List.of())) {
                long distance = Math.abs(ChronoUnit.DAYS.between(date.apply(c), row.date()));
                if (distance <= DAYS && fits.test(row, c)) {
                    pairs.add(new Pair<>(row.index(), c, distance, id.apply(c)));
                }
            }
        }
        pairs.sort(Comparator.comparingLong((Pair<C> p) -> p.distance())
                .thenComparingInt(Pair::row)
                .thenComparingLong(Pair::candidateId));
        Map<Integer, C> result = new HashMap<>();
        Set<Long> taken = new HashSet<>();
        for (Pair<C> p : pairs) {
            if (!result.containsKey(p.row()) && taken.add(p.candidateId())) {
                result.put(p.row(), p.candidate());
            }
        }
        return result;
    }
}
