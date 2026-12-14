package com.giuseppesica.maney.bankimport.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import com.giuseppesica.maney.bankimport.model.RowError;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class TradeRepublicCsvAdapterTest {

    private final TradeRepublicCsvAdapter adapter = new TradeRepublicCsvAdapter();

    @Test
    void readsCashRowsAndSkipsTrades() {
        Statement s = adapter.read(Fixtures.statement("trade-republic.csv"), Fixtures.account("EUR"));

        assertThat(s.rowsRead()).isEqualTo(10);
        assertThat(s.rowsSkipped()).isEqualTo(2);
        assertThat(s.accountIban()).isNull();
        assertThat(s.closingBalance()).isNull();
        assertThat(s.errors())
                .extracting(RowError::row, RowError::message, RowError::warns)
                .containsExactly(
                        tuple(6L, "Trade (BUY Example World Equity (Acc)): record it in Investments", true),
                        tuple(7L, "Trade (BUY Example World Equity (Acc)): record it in Investments", true));
        assertThat(s.rows())
                .extracting(StatementRow::row, StatementRow::date, StatementRow::amount, StatementRow::currency)
                .containsExactly(
                        tuple(2L, LocalDate.of(2026, 11, 2), new BigDecimal("3.25"), "EUR"),
                        // Interest 6.41 with 1.67 tax withheld.
                        tuple(3L, LocalDate.of(2026, 11, 2), new BigDecimal("4.74"), "EUR"),
                        tuple(4L, LocalDate.of(2026, 11, 3), new BigDecimal("-5.70"), "EUR"),
                        tuple(5L, LocalDate.of(2026, 11, 3), new BigDecimal("-450.00"), "EUR"),
                        tuple(8L, LocalDate.of(2026, 11, 5), new BigDecimal("-18.40"), "EUR"),
                        tuple(9L, LocalDate.of(2026, 11, 6), new BigDecimal("-40.00"), "EUR"),
                        tuple(10L, LocalDate.of(2026, 11, 7), new BigDecimal("1500.00"), "EUR"),
                        // A refund stays money in.
                        tuple(11L, LocalDate.of(2026, 11, 8), new BigDecimal("24.90"), "EUR"));
        assertThat(s.rows()).allSatisfy(r -> {
            assertThat(r.externalId()).startsWith("0a000000-");
            assertThat(r.balance()).isNull();
            assertThat(r.kindHint()).isNull();
        });
    }

    @Test
    void cardPaymentsCarryTheMerchantTypeAndTransfersTheRealPayee() {
        Statement s = adapter.read(Fixtures.statement("trade-republic.csv"), Fixtures.account("EUR"));

        assertThat(s.rows())
                .extracting(
                        StatementRow::description,
                        StatementRow::counterparty,
                        StatementRow::counterpartyIban,
                        StatementRow::merchantCategory)
                .containsExactly(
                        tuple(
                                "Cash reward allocation 11111111-2222-3333-4444-555555555555 for reservation:"
                                        + " 66666666-7777-8888-9999-000000000000",
                                "Example World Equity (Acc)",
                                null,
                                null),
                        tuple(
                                "Interest payment for payout collection 0a000000-0000-7000-8000-0000000000aa",
                                null,
                                null,
                                null),
                        // The same name in both columns is kept once.
                        tuple("CORNER MARKET", null, null, "Grocery stores, supermarkets"),
                        // A direct debit: counterparty_name is the user, the description names the creditor.
                        tuple(
                                "Sepa Direct Debit transfer to ACME HOUSING S.R.L. (IE29AIBK93115212345678)",
                                "ACME HOUSING S.R.L.",
                                "IE29AIBK93115212345678",
                                null),
                        tuple("BISTRO LUME MILANO", "Bistro Lume", null, "Restaurants"),
                        tuple(
                                "Outgoing transfer for Mario Rossi (IT02A0366901600123456789012)",
                                "Mario Rossi",
                                "IT02A0366901600123456789012",
                                null),
                        tuple(
                                "Incoming transfer from EXAMPLE COMPANY S.R.L. (IT40S0542811101000000123456)",
                                "EXAMPLE COMPANY S.R.L.",
                                "IT40S0542811101000000123456",
                                null),
                        tuple("NORDIC THREADS", null, null, "Family clothing stores"));
    }

    @Test
    void badCellsAreRowErrors() {
        String header =
                Fixtures.statement("trade-republic.csv").lines().findFirst().orElseThrow();
        String text = header + "\n"
                + "\"\",\"02/11/2026\",\"DEFAULT\",\"CASH\",\"CARD_TRANSACTION\",\"\",\"X\",\"\",\"\","
                + "\"\",\"-1.00\",\"\",\"\",\"EUR\",\"\",\"\",\"\",\"X\",\"id-1\",\"\",\"\",\"\",\"9999\"\n"
                + "\"2026-11-02T00:00:00Z\",\"2026-11-02\",\"DEFAULT\",\"CASH\",\"CARD_TRANSACTION\",\"\",\"Y\",\"\",\"\","
                + "\"\",\"-1.005\",\"\",\"\",\"EUR\",\"\",\"\",\"\",\"Y\",\"id-2\",\"\",\"\",\"\",\"9999\"\n"
                + "\"2026-11-02T00:00:00Z\",\"2026-11-02\",\"DEFAULT\",\"CASH\",\"CARD_TRANSACTION\",\"\",\"Z\",\"\",\"\","
                + "\"\",\"-2.00\",\"-0.50\",\"\",\"EUR\",\"\",\"\",\"\",\"Z\",\"id-3\",\"\",\"\",\"\",\"9999\"\n";

        Statement s = adapter.read(text, Fixtures.account("EUR"));

        assertThat(s.errors()).extracting(RowError::row).containsExactly(2L, 3L);
        assertThat(s.errors().getFirst().message()).contains("02/11/2026");
        // An unknown MCC has no label; a fee is charged on top.
        assertThat(s.rows())
                .extracting(StatementRow::amount, StatementRow::merchantCategory)
                .containsExactly(tuple(new BigDecimal("-2.50"), null));
    }

    @Test
    void rowsAreDatedOnThePaymentDayInItaly() {
        String header =
                Fixtures.statement("trade-republic.csv").lines().findFirst().orElseThrow();
        String text = header + "\n"
                + "\"2026-12-31T23:30:00Z\",\"2026-12-31\",\"DEFAULT\",\"CASH\",\"CARD_TRANSACTION\",\"\",\"A\",\"\",\"\","
                + "\"\",\"-1.00\",\"\",\"\",\"EUR\",\"\",\"\",\"\",\"A\",\"id-1\",\"\",\"\",\"\",\"5411\"\n"
                + "\"2026-07-10T21:59:00Z\",\"2026-07-11\",\"DEFAULT\",\"CASH\",\"CARD_TRANSACTION\",\"\",\"B\",\"\",\"\","
                + "\"\",\"-1.00\",\"\",\"\",\"EUR\",\"\",\"\",\"\",\"B\",\"id-2\",\"\",\"\",\"\",\"5411\"\n"
                + "\"not a time\",\"2026-07-12\",\"DEFAULT\",\"CASH\",\"CARD_TRANSACTION\",\"\",\"C\",\"\",\"\","
                + "\"\",\"-1.00\",\"\",\"\",\"EUR\",\"\",\"\",\"\",\"C\",\"id-3\",\"\",\"\",\"\",\"5411\"\n";

        Statement s = adapter.read(text, Fixtures.account("EUR"));

        // 23:30Z on 31 Dec is 00:30 on 1 Jan in Rome; 21:59Z in July is 23:59 the same day; a bad time falls back.
        assertThat(s.rows())
                .extracting(StatementRow::date)
                .containsExactly(LocalDate.of(2027, 1, 1), LocalDate.of(2026, 7, 10), LocalDate.of(2026, 7, 12));
    }
}
