package com.giuseppesica.maney.importer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.RowIssue;
import java.math.BigDecimal;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;

class NetWorthSheetParserTest {

    private static final YearMonth NOW = YearMonth.of(2026, 12);
    private static final String HEADER = "Date,Liquidity,iShares Core MSCI World,iShares Physical Gold,FTSE All-World,"
            + "Investment Val,Invested,Gains,Total\n";

    @Test
    void readsTheSheetLayoutWithItalianAmounts() {
        String csv = "Storico Patrimonio,,,,,,,,\n"
                + HEADER
                + "01/2024,\"€ 1.004,34\",\"€ 0,00\",\"€ 0,00\",,\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"€ 1.004,34\"\n"
                + "10/2024,\"€ 6,13\",\"€ 2,05\",-,\"€ 0,00\",\"€ 2,05\",\"€ 5,05\",\"-€ 3,00\",\"€ 8,18\"\n"
                + ",,,,,,,,\n";

        NetWorthSheetParser.Result result = NetWorthSheetParser.parse(csv, NOW);

        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).isEmpty();
        assertThat(result.columns())
                .containsExactly("iShares Core MSCI World", "iShares Physical Gold", "FTSE All-World");
        assertThat(result.monthsRead()).isEqualTo(2);
        assertThat(result.months()).hasSize(2);

        NetWorthSheetParser.Month january = result.months().getFirst();
        assertThat(january.row()).isEqualTo(3);
        assertThat(january.month()).isEqualTo(YearMonth.of(2024, 1));
        assertThat(january.liquidity()).isEqualByComparingTo("1004.34");
        assertThat(january.total()).isEqualByComparingTo("1004.34");
        // An empty instrument cell is nothing held.
        assertThat(january.values()).allSatisfy(v -> assertThat(v).isEqualByComparingTo("0"));

        NetWorthSheetParser.Month october = result.months().get(1);
        assertThat(october.values().get(0)).isEqualByComparingTo("2.05");
        assertThat(october.values().get(1)).isEqualByComparingTo("0");
        assertThat(october.investments()).isEqualByComparingTo("2.05");
        assertThat(october.invested()).isEqualByComparingTo("5.05");
        assertThat(october.total()).isEqualByComparingTo("8.18");
    }

    @Test
    void theCurrentAndFutureMonthsAreSkippedWithAWarning() {
        String csv = HEADER
                + "11/2026,\"€ 1,00\",,,,\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"€ 1,00\"\n"
                + "12/2026,\"€ 2,00\",,,,\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"€ 2,00\"\n"
                + "01/2027,,,,,,,,\n";

        NetWorthSheetParser.Result result = NetWorthSheetParser.parse(csv, NOW);

        assertThat(result.months())
                .extracting(NetWorthSheetParser.Month::month)
                .containsExactly(YearMonth.of(2026, 11));
        assertThat(result.monthsRead()).isEqualTo(3);
        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).extracting(RowIssue::row).containsExactly(3L, 4L);
        assertThat(result.warnings().getFirst().message()).contains("12/2026").contains("current month");
        assertThat(result.warnings().get(1).message())
                .contains("01/2027")
                .contains("future")
                .doesNotContain("current month");
    }

    @Test
    void badRowsAreRowErrors() {
        String csv = HEADER
                + "2024-01,\"€ 1,00\",,,,\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"€ 1,00\"\n"
                + "02/2024,,,,,\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"€ 1,00\"\n"
                + "03/2024,\"€ 1,00\",#N/A,,,\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"€ 1,00\"\n"
                + "04/2024,\"€ 1,00\",,,,\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"€ 1,00\"\n"
                + "04/2024,\"€ 1,00\",,,,\"€ 0,00\",\"€ 0,00\",\"€ 0,00\",\"€ 1,00\"\n";

        NetWorthSheetParser.Result result = NetWorthSheetParser.parse(csv, NOW);

        assertThat(result.months()).extracting(NetWorthSheetParser.Month::month).containsExactly(YearMonth.of(2024, 4));
        assertThat(result.errors()).extracting(RowIssue::row).containsExactly(2L, 3L, 4L, 6L);
        assertThat(result.errors().get(0).message()).contains("not a month");
        assertThat(result.errors().get(1).message()).contains("Liquidity").contains("empty");
        assertThat(result.errors().get(2).message()).contains("#N/A");
        assertThat(result.errors().get(3).message()).contains("twice");
    }

    @Test
    void parsesItalianAndPlainAmounts() {
        assertThat(NetWorthSheetParser.parseAmount("€ 1.004,34", "x")).isEqualByComparingTo("1004.34");
        assertThat(NetWorthSheetParser.parseAmount("-€ 3,00", "x")).isEqualByComparingTo("-3");
        assertThat(NetWorthSheetParser.parseAmount("€ -3,00", "x")).isEqualByComparingTo("-3");
        assertThat(NetWorthSheetParser.parseAmount("€ 12.345.678,90", "x")).isEqualByComparingTo("12345678.90");
        assertThat(NetWorthSheetParser.parseAmount("1.004", "x")).isEqualByComparingTo("1004");
        assertThat(NetWorthSheetParser.parseAmount("1004.5", "x")).isEqualByComparingTo("1004.5");
        assertThat(NetWorthSheetParser.parseAmount("0,123456", "x")).isEqualTo(new BigDecimal("0.1235"));
        assertThatThrownBy(() -> NetWorthSheetParser.parseAmount("abc", "x"))
                .isInstanceOf(SheetCsvParser.RowException.class);
    }

    @Test
    void readsItalianAndEnglishAmounts() {
        assertThat(NetWorthSheetParser.parseAmount("1.234,56", "x")).isEqualByComparingTo("1234.56");
        assertThat(NetWorthSheetParser.parseAmount("1,234.56", "x")).isEqualByComparingTo("1234.56");
        assertThat(NetWorthSheetParser.parseAmount("45,363817", "x")).isEqualTo(new BigDecimal("45.3638"));
        assertThat(NetWorthSheetParser.parseAmount("4.41", "x")).isEqualByComparingTo("4.41");
        assertThat(NetWorthSheetParser.parseAmount("€1,004.34", "x")).isEqualByComparingTo("1004.34");
        assertThat(NetWorthSheetParser.parseAmount("-€ 3,00", "x")).isEqualByComparingTo("-3");
        // Thousands only, Italian style, stays a whole number.
        assertThat(NetWorthSheetParser.parseAmount("€ 1.004", "x")).isEqualByComparingTo("1004");
        assertThat(NetWorthSheetParser.parseAmount("€ 1.004.567", "x")).isEqualByComparingTo("1004567");
        assertThatThrownBy(() -> NetWorthSheetParser.parseAmount("1.234.56", "x"))
                .isInstanceOf(SheetCsvParser.RowException.class);
    }

    @Test
    void anotherLayoutIsRejectedWithAClearError() {
        assertThatThrownBy(() -> NetWorthSheetParser.parse("Data,Importo,Da,A\n01/01/2025,1,X,\n", NOW))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Storico Patrimonio");
        assertThatThrownBy(() -> NetWorthSheetParser.parse(
                        "Date,Liquidity,World,Investment Value,Invested,Gains\n01/2024,1,1,1,1,0\n", NOW))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Total");
    }
}
