package com.giuseppesica.maney.bankimport.service;

import static com.giuseppesica.maney.bankimport.service.StatementRow.KindHint.TRANSFER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import com.giuseppesica.maney.bankimport.model.RowError;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RevolutReportAdapterTest {

    private final RevolutReportAdapter adapter = new RevolutReportAdapter();

    @ParameterizedTest
    @CsvSource({"revolut-report-it.csv", "revolut-report-en.csv"})
    void readsTheCurrentAccountInTheAccountsCurrency(String file) {
        Statement s = adapter.read(Fixtures.statement(file), Fixtures.account("EUR"));

        assertThat(s.rowsRead()).isEqualTo(5);
        assertThat(s.rowsSkipped()).isZero();
        assertThat(s.accountIban()).isEqualTo("IT02A0366901600123456789012");
        assertThat(s.closingBalance()).isEqualByComparingTo("1130.10");
        assertThat(s.closingDate()).isEqualTo(LocalDate.of(2026, 11, 12));
        assertThat(s.rows())
                .extracting(
                        StatementRow::date,
                        StatementRow::amount,
                        StatementRow::balance,
                        StatementRow::counterparty,
                        StatementRow::kindHint)
                .containsExactly(
                        tuple(
                                LocalDate.of(2026, 11, 2),
                                new BigDecimal("-19.90"),
                                new BigDecimal("180.10"),
                                null,
                                null),
                        tuple(
                                LocalDate.of(2026, 11, 5),
                                new BigDecimal("50.00"),
                                new BigDecimal("230.10"),
                                null,
                                TRANSFER),
                        tuple(
                                LocalDate.of(2026, 11, 6),
                                new BigDecimal("40.00"),
                                new BigDecimal("270.10"),
                                "MARIO ROSSI",
                                TRANSFER),
                        // "9 Nov" / "9 nov": month names in any case.
                        tuple(
                                LocalDate.of(2026, 11, 9),
                                new BigDecimal("-25.00"),
                                new BigDecimal("245.10"),
                                "LUCA BIANCHI",
                                null),
                        tuple(
                                LocalDate.of(2026, 11, 12),
                                new BigDecimal("885.00"),
                                new BigDecimal("1130.10"),
                                null,
                                null));
        assertThat(s.rows()).allSatisfy(r -> {
            assertThat(r.currency()).isNull();
            assertThat(r.merchantCategory()).isNull();
            assertThat(r.externalId()).isNull();
        });
        // The savings section's interest row is not imported, with one warning.
        assertThat(s.errors()).extracting(RowError::row, RowError::warns).containsExactly(tuple(0L, true));
        assertThat(s.errors().getFirst().message()).contains("savings and investment sections (1 rows)");
    }

    @Test
    void theItalianReportIsRepairedBeforeItIsRead() {
        Statement s = adapter.read(Fixtures.statement("revolut-report-it.csv"), Fixtures.account("EUR"));

        assertThat(s.rows().getFirst().description()).isEqualTo("Città Libri");
        assertThat(s.rows().get(1).description()).isEqualTo("Ricarica di Apple Pay con *****");
    }

    @Test
    void picksTheSectionByCurrency() {
        Statement s = adapter.read(Fixtures.statement("revolut-report-it.csv"), Fixtures.account("USD"));

        assertThat(s.accountIban()).isNull();
        assertThat(s.closingBalance()).isEqualByComparingTo("20.00");
        assertThat(s.closingDate()).isEqualTo(LocalDate.of(2026, 11, 21));
        // The 0.50 fee is already in the -1.00: the balance goes from 21.00 to 20.00.
        assertThat(s.rows())
                .extracting(StatementRow::row, StatementRow::amount, StatementRow::kindHint)
                .containsExactly(
                        tuple(60L, new BigDecimal("21.00"), TRANSFER), tuple(61L, new BigDecimal("-1.00"), null));
        assertThat(s.errors()).noneMatch(e -> e.row() == 61);
    }

    /** An English report with one GBP account, its opening balance and the given transaction rows. */
    private static String gbpReport(String openingBalance, String... rows) {
        return """
                Current accounts Summaries,,,,,,,,
                Personal account (GBP),,,,,,,,
                ,,Opening balance,%s,,,,,
                ---------,,,,,,,,
                Current accounts Transaction statements,,,,,,,,
                Personal account (GBP),,,,,,,,
                Date,Description,Category,Money in/out,Balance,Taxes withheld,Other taxes,Fees
                %s
                Total,,,,,,,,
                """.formatted(openingBalance, String.join("\n", rows));
    }

    @Test
    void taxesAndFeesAreSubtractedOnlyWhenTheBalancesSaySo() {
        Statement s = adapter.read(
                gbpReport(
                        "£100.00",
                        // Already in the amount: 100 - 10 = 90.
                        "1 Sept 2026,Shop,Merchant,-£10.00,£90.00,£0.00,£0.00,£0.50",
                        // Not in it: 90 - 10 - 0.50 = 79.50.
                        "2 Sep 2026,Shop,Merchant,-£10.00,£79.50,£0.00,£0.00,£0.50",
                        // Neither: subtracted, with a warning.
                        "3 Sep 2026,Shop,Merchant,-£10.00,£50.00,£0.25,£0.00,£0.50",
                        // No balance to check: subtracted, with a warning.
                        "4 Sep 2026,Shop,Merchant,-£10.00,,£0.00,£0.00,£0.50"),
                Fixtures.account("GBP"));

        assertThat(s.rows())
                .extracting(StatementRow::amount)
                .containsExactly(
                        new BigDecimal("-10.00"),
                        new BigDecimal("-10.50"),
                        new BigDecimal("-10.75"),
                        new BigDecimal("-10.50"));
        assertThat(s.errors()).extracting(RowError::row).containsExactly(10L, 11L);
        assertThat(s.errors()).allSatisfy(e -> {
            assertThat(e.warns()).isTrue();
            assertThat(e.message()).contains("were subtracted");
        });
    }

    @Test
    void currenciesWrittenInLettersOrSignsAreStripped() {
        Statement s = adapter.read(
                gbpReport(
                        "",
                        "1 Sep 2026,A,Merchant,CHF -1.00,,,,",
                        "2 Sep 2026,B,Merchant,-2.00 zł,,,,",
                        "3 Sep 2026,C,Merchant,kr. 3.00,,,,",
                        "4 Sep 2026,D,Merchant,\"-₹1,004.00\",\"£1,000.00\",,,",
                        "5 Sep 2026,E,Merchant,12.00 euros,,,,"),
                Fixtures.account("GBP"));

        assertThat(s.rows())
                .extracting(StatementRow::amount, StatementRow::balance)
                .containsExactly(
                        tuple(new BigDecimal("-1.00"), null),
                        tuple(new BigDecimal("-2.00"), null),
                        tuple(new BigDecimal("3.00"), null),
                        tuple(new BigDecimal("-1004.00"), new BigDecimal("1000.00")));
        // A word is not a currency.
        assertThat(s.errors()).extracting(RowError::row).containsExactly(12L);
    }

    @Test
    void noCurrentAccountInTheCurrencyIsA400NamingTheOnesFound() {
        assertThatThrownBy(() -> adapter.read(Fixtures.statement("revolut-report-it.csv"), Fixtures.account("GBP")))
                .isInstanceOfSatisfying(BadRequestException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.STATEMENT_NO_ACCOUNT_SECTION);
                    assertThat(e.getProperties()).containsEntry("currencies", List.of("EUR", "USD"));
                    assertThat(e.getMessage()).contains("GBP").contains("EUR, USD");
                });
    }

    @ParameterizedTest
    @CsvSource({
        "4 dic 2026,2026-12-04",
        "25 Mar 2026,2026-03-25",
        "1 AGO 2025,2025-08-01",
        "31 Dec 2026,2026-12-31",
        "9 sett 2026,2026-09-09",
        "9 set 2026,2026-09-09"
    })
    void readsItalianAndEnglishDates(String text, LocalDate expected) {
        assertThat(RevolutReportAdapter.date(text)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"31 feb 2026", "4 foo 2026", "2026-12-04", "4 dic"})
    void refusesOtherDates(String text) {
        assertThatThrownBy(() -> RevolutReportAdapter.date(text)).isInstanceOf(BankCsvParser.RowException.class);
    }
}
