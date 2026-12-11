package com.giuseppesica.maney.bankimport.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.bankimport.service.DuplicateFinder.Candidate;
import com.giuseppesica.maney.bankimport.service.DuplicateFinder.Match;
import com.giuseppesica.maney.bankimport.service.DuplicateFinder.Row;
import com.giuseppesica.maney.bankimport.service.DuplicateFinder.Type;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DuplicateFinderTest {

    private static final long ACCOUNT = 1;
    private static final long OTHER_ACCOUNT = 2;
    private static final LocalDate DAY = LocalDate.of(2026, 12, 10);

    private static Candidate candidate(long id, int dayOffset, TransactionKind kind, String amount, Long importedInto) {
        return new Candidate(id, DAY.plusDays(dayOffset), kind, new BigDecimal(amount), importedInto);
    }

    private static Row row(int index, int dayOffset, String amount) {
        return new Row(index, DAY.plusDays(dayOffset), new BigDecimal(amount));
    }

    @Test
    void aHandEnteredTransactionWithinThreeDaysIsAPossibleDuplicateMatchedOnce() {
        DuplicateFinder finder = new DuplicateFinder(
                List.of(
                        candidate(1, -3, TransactionKind.EXPENSE, "-12.3000", null),
                        candidate(2, 1, TransactionKind.EXPENSE, "-12.30", null),
                        candidate(3, 4, TransactionKind.EXPENSE, "-12.30", null)),
                ACCOUNT);

        // Three identical rows: the closest transaction, then the other one; 4 days away is too far.
        Map<Integer, Match> matches =
                finder.assign(List.of(row(0, 0, "-12.30"), row(1, 0, "-12.30"), row(2, 0, "-12.30")));

        assertThat(matches)
                .containsOnly(
                        Map.entry(0, new Match(2L, Type.HAND_ENTERED)), Map.entry(1, new Match(1L, Type.HAND_ENTERED)));
    }

    @Test
    void pairsAreAssignedClosestFirstAcrossTheWholeFile() {
        // Dec 5 entered first (lower id), Dec 1 after. Rows of Dec 3 and Dec 5, in that order: a greedy match per row
        // would give Dec 5 to the Dec 3 row (2 days, lower id) and leave the Dec 5 row with nothing.
        LocalDate dec1 = LocalDate.of(2026, 12, 1);
        LocalDate dec3 = LocalDate.of(2026, 12, 3);
        LocalDate dec5 = LocalDate.of(2026, 12, 5);
        DuplicateFinder finder = new DuplicateFinder(
                List.of(
                        new Candidate(10L, dec5, TransactionKind.EXPENSE, new BigDecimal("-9.90"), null),
                        new Candidate(11L, dec1, TransactionKind.EXPENSE, new BigDecimal("-9.90"), null)),
                ACCOUNT);

        Map<Integer, Match> matches = finder.assign(
                List.of(new Row(0, dec3, new BigDecimal("-9.90")), new Row(1, dec5, new BigDecimal("-9.90"))));

        assertThat(matches)
                .containsOnly(
                        Map.entry(0, new Match(11L, Type.HAND_ENTERED)),
                        Map.entry(1, new Match(10L, Type.HAND_ENTERED)));
    }

    @Test
    void theAmountAndItsSignMustMatch() {
        DuplicateFinder finder =
                new DuplicateFinder(List.of(candidate(1, 0, TransactionKind.INCOME, "12.30", null)), ACCOUNT);
        assertThat(finder.assign(List.of(row(0, 0, "-12.30"), row(1, 0, "12.31"))))
                .isEmpty();
        assertThat(finder.assign(List.of(row(0, 0, "12.3"))))
                .containsOnly(Map.entry(0, new Match(1L, Type.HAND_ENTERED)));
    }

    @Test
    void aTransferImportedFromTheOtherAccountIsTheOtherSide() {
        DuplicateFinder finder = new DuplicateFinder(
                List.of(
                        candidate(1, 0, TransactionKind.TRANSFER, "100", OTHER_ACCOUNT),
                        candidate(2, 0, TransactionKind.EXPENSE, "-5", ACCOUNT),
                        candidate(3, 0, TransactionKind.EXPENSE, "-6", OTHER_ACCOUNT),
                        candidate(4, 0, TransactionKind.ADJUSTMENT, "-7", null)),
                ACCOUNT);

        Map<Integer, Match> matches =
                finder.assign(List.of(row(0, 0, "100"), row(1, 0, "-5"), row(2, 0, "-6"), row(3, 0, "-7")));

        // Imported into this account: the fingerprint check handles it. Balance adjustments are never a bank movement.
        assertThat(matches).containsOnly(Map.entry(0, new Match(1L, Type.OTHER_SIDE)));
    }
}
