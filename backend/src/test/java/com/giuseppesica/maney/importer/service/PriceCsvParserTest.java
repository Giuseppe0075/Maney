package com.giuseppesica.maney.importer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.RowIssue;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PriceCsvParserTest {

    @Test
    void readsCommaSeparatedIsoRows() {
        PriceCsvParser.Result result = PriceCsvParser.parse(
                "isin,date,close\nie00b4l5y983,2024-03-28,85.123456\n\nIE00B4L5Y983,2024-03-29,86\n");

        assertThat(result.errors()).isEmpty();
        assertThat(result.rowsRead()).isEqualTo(2);
        assertThat(result.rows()).hasSize(2);
        PriceCsvParser.Row first = result.rows().getFirst();
        assertThat(first.row()).isEqualTo(2);
        assertThat(first.isin()).isEqualTo("IE00B4L5Y983");
        assertThat(first.date()).isEqualTo(LocalDate.of(2024, 3, 28));
        assertThat(first.close()).isEqualByComparingTo("85.123456");
        assertThat(first.currency()).isNull();
    }

    @Test
    void readsSemicolonSeparatedItalianRowsInAnyColumnOrder() {
        PriceCsvParser.Result result =
                PriceCsvParser.parse("Date;Close;ISIN;Currency\n28/03/2024;1.234,5;IE00B4L5Y983;usd\n");

        assertThat(result.errors()).isEmpty();
        PriceCsvParser.Row row = result.rows().getFirst();
        assertThat(row.date()).isEqualTo(LocalDate.of(2024, 3, 28));
        assertThat(row.close()).isEqualByComparingTo("1234.5");
        assertThat(row.currency()).isEqualTo("USD");
    }

    @Test
    void readsItalianAndEnglishCloses() {
        PriceCsvParser.Result result = PriceCsvParser.parse("isin;date;close\n"
                + "IE00B4L5Y983;2024-03-01;1.234,56\n"
                + "IE00B4L5Y983;2024-03-04;1,234.56\n"
                + "IE00B4L5Y983;2024-03-05;45,363817\n"
                + "IE00B4L5Y983;2024-03-06;4.41\n"
                + "IE00B4L5Y983;2024-03-07;€1,004.34\n"
                + "IE00B4L5Y983;2024-03-08;€ 3,00\n"
                + "IE00B4L5Y983;2024-03-11;1.234.56\n"
                + "IE00B4L5Y983;2024-03-12;-€ 3,00\n");

        assertThat(result.rows())
                .extracting(PriceCsvParser.Row::close)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(
                        new BigDecimal("1234.56"),
                        new BigDecimal("1234.56"),
                        new BigDecimal("45.363817"),
                        new BigDecimal("4.41"),
                        new BigDecimal("1004.34"),
                        new BigDecimal("3.00"));
        assertThat(result.errors()).extracting(RowIssue::row).containsExactly(8L, 9L);
        assertThat(result.errors().get(0).message()).contains("more than once");
        assertThat(result.errors().get(1).message()).contains("greater than zero");
    }

    @Test
    void badRowsAreRowErrors() {
        PriceCsvParser.Result result = PriceCsvParser.parse("isin,date,close,currency\n"
                + ",2024-03-28,1\n"
                + "IE00B4L5Y983,31/02/2024,1\n"
                + "IE00B4L5Y983,2024-03-28,0\n"
                + "IE00B4L5Y983,2024-03-28,1.1234567\n"
                + "IE00B4L5Y983,2024-03-28,abc\n"
                + "IE00B4L5Y983,2024-03-28,1,EURO\n"
                + "IE00B4L5Y983,2024-03-28,-2\n");

        assertThat(result.rows()).isEmpty();
        assertThat(result.rowsRead()).isEqualTo(7);
        assertThat(result.errors()).extracting(RowIssue::row).containsExactly(2L, 3L, 4L, 5L, 6L, 7L, 8L);
        assertThat(result.errors().get(1).message()).contains("not a date");
        assertThat(result.errors().get(2).message()).contains("greater than zero");
        assertThat(result.errors().get(3).message()).contains("6 decimals");
        assertThat(result.errors().get(5).message()).contains("currency");
    }

    @Test
    void theHeaderIsRequired() {
        assertThatThrownBy(() -> PriceCsvParser.parse("IE00B4L5Y983,2024-03-28,85\n"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("header");
        assertThatThrownBy(() -> PriceCsvParser.parse("isin,date\nIE00B4L5Y983,2024-03-28\n"))
                .isInstanceOf(BadRequestException.class);
    }
}
