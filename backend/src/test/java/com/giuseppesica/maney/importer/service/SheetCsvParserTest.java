package com.giuseppesica.maney.importer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.common.exception.BadRequestException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SheetCsvParserTest {

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "55,65|55.65",
                "1.004,34|1004.34",
                "€ 1.004,34|1004.34",
                "\\-79,80|79.80",
                "1004.34|1004.34",
                "1,004.34|1004.34",
                "1.234.567,89|1234567.89",
                "1,234,567.89|1234567.89",
                "1,234,567|1234567",
                "0.500|0.5",
                "1.004|1004",
                "12|12"
            })
    void readsAmounts(String text, String expected) {
        assertThat(SheetCsvParser.parseAmount(text)).isEqualByComparingTo(new BigDecimal(expected));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {"''", "0,00", "abc", "1,234", "1,500", "12,000", "-1,500", "12,34.56", "1,500.000", "55,65."})
    void rejectsEmptyZeroOrMalformedAmounts(String text) {
        assertThatThrownBy(() -> SheetCsvParser.parseAmount(text)).isInstanceOf(SheetCsvParser.RowException.class);
    }

    @Test
    void readsDates() {
        assertThat(SheetCsvParser.parseDate("30/11/2026")).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(SheetCsvParser.parseDate("1/2/2026")).isEqualTo(LocalDate.of(2026, 2, 1));
        assertThat(SheetCsvParser.parseDate("2026-02-01")).isEqualTo(LocalDate.of(2026, 2, 1));
        assertThatThrownBy(() -> SheetCsvParser.parseDate("31/02/2026"))
                .isInstanceOf(SheetCsvParser.RowException.class);
    }

    @Test
    void splitsTheEmojiFromTheCategoryName() {
        assertThat(CategoryLabel.parse("🎾 Sport")).isEqualTo(new CategoryLabel("🎾", "Sport"));
        assertThat(CategoryLabel.parse("✈️ Viaggi")).isEqualTo(new CategoryLabel("✈️", "Viaggi"));
        assertThat(CategoryLabel.parse("💇 Cura / Benessere")).isEqualTo(new CategoryLabel("💇", "Cura / Benessere"));
        assertThat(CategoryLabel.parse("Cura / Benessere")).isEqualTo(new CategoryLabel(null, "Cura / Benessere"));
    }

    @Test
    void findsTheHeaderAndAcceptsSemicolonsAndByteOrderMarks() {
        String csv =
                "﻿Riepilogo;;;;;\nData;Categoria;Importo;Da;A;Tracciamento\n" + "30/11/2026;Spesa;12,30;Banca;;sì\n";

        SheetCsvParser.Result result = SheetCsvParser.parse(csv);

        assertThat(result.errors()).isEmpty();
        assertThat(result.rows()).singleElement().satisfies(row -> {
            assertThat(row.row()).isEqualTo(3);
            assertThat(row.amount()).isEqualByComparingTo("12.30");
            assertThat(row.from()).isEqualTo("Banca");
            assertThat(row.to()).isNull();
            assertThat(row.tracked()).isTrue();
        });
    }

    @Test
    void reportsRowsWithoutAccountsAndUnknownTrackingValues() {
        String csv = "Data,Importo,Da,A,Tracciamento in Entrate/Uscite\n"
                + "30/11/2026,\"1,00\",,,\n"
                + "30/11/2026,\"1,00\",Banca,Banca,\n"
                + "30/11/2026,\"1,00\",Banca,,forse\n";

        SheetCsvParser.Result result = SheetCsvParser.parse(csv);

        assertThat(result.errors()).extracting(i -> i.row()).containsExactly(2L, 3L);
        assertThat(result.warnings()).extracting(i -> i.row()).contains(4L);
        assertThat(result.rows())
                .singleElement()
                .satisfies(row -> assertThat(row.tracked()).isNull());
    }

    @Test
    void findsEnglishHeadersInAnyOrderAndIgnoresOtherColumns() {
        String csv = "To,From,Amount,Balance,Date,Description,Category,Subcategory,Tags,Counted\n"
                + ",Bank,\"1,012.50\",99,2026-01-14,Market,Groceries,Fruit,\"rome, trip\",no\n";

        SheetCsvParser.Result result = SheetCsvParser.parse(csv);

        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).isEmpty();
        assertThat(result.rows()).singleElement().satisfies(row -> {
            assertThat(row.date()).isEqualTo(LocalDate.of(2026, 1, 14));
            assertThat(row.amount()).isEqualByComparingTo("1012.50");
            assertThat(row.from()).isEqualTo("Bank");
            assertThat(row.to()).isNull();
            assertThat(row.note()).isEqualTo("Market");
            assertThat(row.category()).isEqualTo("Groceries");
            assertThat(row.subcategory()).isEqualTo("Fruit");
            assertThat(row.tags()).containsExactly("rome", "trip");
            assertThat(row.tracked()).isFalse();
        });
    }

    @Test
    void readsTheColumnNamedAfterTheCategoryOnlyInTheOriginalSheet() {
        String row = "30/11/2026;1,00;Banca;;Sport;320\n";

        assertThat(SheetCsvParser.parse("Data;Importo;Da;A;Categoria;Sport\n" + row)
                        .rows()
                        .getFirst()
                        .subcategory())
                .isNull();
        assertThat(SheetCsvParser.parse("Data;Importo;Da;A;Categoria;Sport;Tracciamento in Entrate/Uscite\n" + row)
                        .rows()
                        .getFirst()
                        .subcategory())
                .isEqualTo("320");
    }

    @Test
    void findsTheSeparatorBelowATitleLine() {
        SheetCsvParser.Result result =
                SheetCsvParser.parse("Movimenti, 2026\nData;Importo;Da;A\n14/01/2026;12,50;Banca;\n");

        assertThat(result.rows())
                .singleElement()
                .satisfies(row -> assertThat(row.amount()).isEqualByComparingTo("12.50"));
    }

    @Test
    void reportsTextsThatAreTooLong() {
        String header = "Date,Amount,From,To,Category,Notes,Tags\n";
        String csv = header
                + "2026-01-01,1.00,Bank,,Food," + "n".repeat(256) + ",\n"
                + "2026-01-01,1.00," + "b".repeat(101) + ",,Food,,\n"
                + "2026-01-01,1.00,Bank,,Food,," + "t".repeat(51) + "\n"
                + "2026-01-01,1.00,Bank,,Food," + "n".repeat(255) + ",\n";

        SheetCsvParser.Result result = SheetCsvParser.parse(csv);

        assertThat(result.errors()).extracting(i -> i.row()).containsExactly(2L, 3L, 4L);
        assertThat(result.rows()).hasSize(1);
    }

    @Test
    void warnsOnceAboutMinusSignsAndOnlyForMissingCategoriesThatMatter() {
        String csv = "Date,Amount,From,To,Category\n"
                + "2026-01-01,-1.00,Bank,,Food\n"
                + "2026-01-02,-2.00,Bank,,Food\n"
                + "2026-01-03,3.00,Bank,Savings,\n"
                + "2026-01-04,4.00,Bank,,\n";

        SheetCsvParser.Result result = SheetCsvParser.parse(csv);

        assertThat(result.rows()).hasSize(4);
        // The transfer on row 4 needs no category; the expense on row 5 does.
        assertThat(result.warnings()).extracting(i -> i.row()).containsExactlyInAnyOrder(2L, 5L);
        assertThat(result.warnings()).anySatisfy(w -> assertThat(w.message()).contains("2 rows"));
    }

    @Test
    void listsACategoryOnceHoweverItIsCapitalized() {
        String csv = "Date,Amount,From,To,Category,Subcategory\n"
                + "2026-01-01,1.00,Bank,,Personal care,Hair\n"
                + "2026-01-02,2.00,Bank,,Personal Care,hair\n";

        assertThat(SheetCsvParser.parse(csv).categories())
                .containsExactlyInAnyOrderEntriesOf(Map.of("Personal care", 2, "Personal care › Hair", 2));
    }

    @Test
    void rejectsFilesWithoutTheMovementColumns() {
        assertThatThrownBy(() -> SheetCsvParser.parse("Date,Liquidity\n01/2024,1\n"))
                .isInstanceOf(BadRequestException.class);
    }
}
