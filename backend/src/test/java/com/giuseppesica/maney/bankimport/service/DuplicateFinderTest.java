package com.giuseppesica.maney.bankimport.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.giuseppesica.maney.bankimport.service.DuplicateFinder.Candidate;
import com.giuseppesica.maney.bankimport.service.DuplicateFinder.Match;
import com.giuseppesica.maney.bankimport.service.DuplicateFinder.Type;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class DuplicateFinderTest {

    private static final long ACCOUNT = 1;
    private static final long OTHER_ACCOUNT = 2;
    private static final LocalDate DAY = LocalDate.of(2026, 12, 10);

    private static Candidate candidate(long id, int dayOffset, TransactionKind kind, String amount, Long importedInto) {
        return new Candidate(id, DAY.plusDays(dayOffset), kind, new BigDecimal(amount), importedInto);
    }

    @Test
    void aHandEnteredTransactionWithinThreeDaysIsAPossibleDuplicateClaimedOnce() {
        DuplicateFinder finder = new DuplicateFinder(
                List.of(
                        candidate(1, -3, TransactionKind.EXPENSE, "-12.3000", null),
                        candidate(2, 1, TransactionKind.EXPENSE, "-12.30", null),
                        candidate(3, 4, TransactionKind.EXPENSE, "-12.30", null)),
                ACCOUNT);

        // Closest date first, then the other one; 4 days away is too far.
        assertThat(finder.claim(DAY, new BigDecimal("-12.30"))).contains(new Match(2L, Type.HAND_ENTERED));
        assertThat(finder.claim(DAY, new BigDecimal("-12.30"))).contains(new Match(1L, Type.HAND_ENTERED));
        assertThat(finder.claim(DAY, new BigDecimal("-12.30"))).isEmpty();
    }

    @Test
    void theAmountAndItsSignMustMatch() {
        DuplicateFinder finder =
                new DuplicateFinder(List.of(candidate(1, 0, TransactionKind.INCOME, "12.30", null)), ACCOUNT);
        assertThat(finder.claim(DAY, new BigDecimal("-12.30"))).isEmpty();
        assertThat(finder.claim(DAY, new BigDecimal("12.31"))).isEmpty();
        assertThat(finder.claim(DAY, new BigDecimal("12.3"))).contains(new Match(1L, Type.HAND_ENTERED));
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

        assertThat(finder.claim(DAY, new BigDecimal("100"))).contains(new Match(1L, Type.OTHER_SIDE));
        // Imported into this account: the fingerprint check handles it.
        assertThat(finder.claim(DAY, new BigDecimal("-5"))).isEmpty();
        assertThat(finder.claim(DAY, new BigDecimal("-6"))).isEmpty();
        // Balance adjustments are never a bank movement.
        assertThat(finder.claim(DAY, new BigDecimal("-7"))).isEmpty();
    }
}
