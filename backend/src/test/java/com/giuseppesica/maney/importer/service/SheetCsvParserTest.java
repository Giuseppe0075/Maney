package com.giuseppesica.maney.importer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.common.exception.BadRequestException;
import java.math.BigDecimal;
import java.time.LocalDate;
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
                "1.004|1004",
                "12|12"
            })
    void readsItalianAmounts(String text, String expected) {
        assertThat(SheetCsvParser.parseAmount(text)).isEqualByComparingTo(new BigDecimal(expected));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {"''", "0,00", "abc", "1,234"})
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
    void rejectsFilesWithoutTheMovementColumns() {
        assertThatThrownBy(() -> SheetCsvParser.parse("Date,Liquidity\n01/2024,1\n"))
                .isInstanceOf(BadRequestException.class);
    }
}
