package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Matches bank rows with ledger transactions already on the account: same signed amount, at most {@value #DAYS} days
 * apart. Each transaction matches at most one row (the first to claim it, closest date first).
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

    private final Map<BigDecimal, List<Candidate>> byAmount;
    private final Long accountId;
    private final Set<Long> claimed = new HashSet<>();

    DuplicateFinder(List<Candidate> candidates, Long accountId) {
        this.byAmount = candidates.stream()
                .collect(Collectors.groupingBy(c -> c.amount().stripTrailingZeros()));
        this.accountId = accountId;
    }

    Optional<Match> claim(LocalDate date, BigDecimal amount) {
        Optional<Candidate> best = byAmount.getOrDefault(amount.stripTrailingZeros(), List.of()).stream()
                .filter(c -> !claimed.contains(c.transactionId()))
                .filter(c -> Math.abs(ChronoUnit.DAYS.between(c.date(), date)) <= DAYS)
                .filter(c -> type(c) != null)
                .min(Comparator.comparingLong((Candidate c) -> Math.abs(ChronoUnit.DAYS.between(c.date(), date)))
                        .thenComparing(Candidate::transactionId));
        best.ifPresent(c -> claimed.add(c.transactionId()));
        return best.map(c -> new Match(c.transactionId(), type(c)));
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
}
