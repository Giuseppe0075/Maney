package com.giuseppesica.maney.bankimport.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import com.giuseppesica.maney.bankimport.model.MappingSettings;
import com.giuseppesica.maney.bankimport.model.RowError;
import com.giuseppesica.maney.bankimport.service.BankCsvParser.ParsedRow;
import com.giuseppesica.maney.common.exception.BadRequestException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BankCsvParserTest {

    static final String REVOLUT_HEADER =
            "Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance\n";

    /** An Italian bank: a title line, the header on line 2, separate debit/credit columns. */
    static final MappingSettings ITALIAN = new MappingSettings(
            ";",
            ",",
            "dd/MM/yyyy",
            2,
            "Data contabile",
            null,
            "Uscite",
            "Entrate",
            "Descrizione",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    @Test
    void readsARevolutStatement() {
        String csv = REVOLUT_HEADER
                + "CARD_PAYMENT,Current,2026-12-01 09:12:01,2026-12-02 10:28:16,Esselunga,-55.65,0.00,EUR,COMPLETED,944.35\n"
                + "CARD_PAYMENT,Current,2026-12-03 12:00:00,2026-12-03 12:00:05,Amazon.it*AB12CD,-10.00,0.50,EUR,COMPLETED,933.85\n"
                + "TOPUP,Current,2026-12-04 08:00:00,2026-12-04 08:00:01,Top-Up by *1234,1000.00,0.00,EUR,COMPLETED,1933.85\n"
                + "CARD_PAYMENT,Current,2026-12-05 08:00:00,,Bar Centrale,-2.00,0.00,EUR,PENDING,\n"
                + "CARD_PAYMENT,Current,2026-12-05 08:00:00,2026-12-05 09:00:00,Refused,-3.00,0.00,EUR,REVERTED,\n";

        BankCsvParser.Result result = BankCsvParser.parse(csv, BankPresets.REVOLUT);

        assertThat(result.errors()).isEmpty();
        assertThat(result.rowsRead()).isEqualTo(5);
        assertThat(result.rowsSkipped()).isEqualTo(2);
        assertThat(result.rows())
                .extracting(ParsedRow::row, ParsedRow::date, ParsedRow::description, ParsedRow::currency)
                .containsExactly(
                        tuple(2L, LocalDate.of(2026, 12, 2), "Esselunga", "EUR"),
                        tuple(3L, LocalDate.of(2026, 12, 3), "Amazon.it*AB12CD", "EUR"),
                        tuple(4L, LocalDate.of(2026, 12, 4), "Top-Up by *1234", "EUR"));
        assertThat(result.rows().get(0).amount()).isEqualByComparingTo("-55.65");
        // A 0.50 fee on a 10.00 payment takes 10.50 out of the account.
        assertThat(result.rows().get(1).amount()).isEqualByComparingTo("-10.50");
        assertThat(result.rows().get(2).amount()).isEqualByComparingTo("1000.00");
        assertThat(result.rows().get(2).balance()).isEqualByComparingTo("1933.85");
    }

    @Test
    void aFeeOnAnIncomingRowLowersIt() {
        String csv = REVOLUT_HEADER
                + "TRANSFER,Current,2026-12-01 09:00:00,2026-12-01 09:00:00,From Mario,20.00,1.00,EUR,COMPLETED,20.00\n";
        assertThat(BankCsvParser.parse(csv, BankPresets.REVOLUT)
                        .rows()
                        .getFirst()
                        .amount())
                .isEqualByComparingTo("19.00");
    }

    @Test
    void readsItalianFormatsWithDebitAndCreditColumns() {
        String csv = "Estratto conto;;;;\n"
                + "Data contabile;Data valuta;Descrizione;Uscite;Entrate\n"
                + "08/12/2026;08/12/2026;PAGAMENTO POS ESSELUNGA;1.234,56;\n"
                + "09/12/2026;09/12/2026;STIPENDIO;;2.000,00\n"
                + "10/12/2026;10/12/2026;\"Bonifico a Mario; Rossi\";-12,50;\n"
                + ";;;;\n";

        BankCsvParser.Result result = BankCsvParser.parse(csv, ITALIAN);

        assertThat(result.errors()).isEmpty();
        assertThat(result.rowsRead()).isEqualTo(3);
        assertThat(result.rows())
                .extracting(ParsedRow::date, ParsedRow::amount, ParsedRow::description)
                .containsExactly(
                        tuple(LocalDate.of(2026, 12, 8), new BigDecimal("-1234.56"), "PAGAMENTO POS ESSELUNGA"),
                        tuple(LocalDate.of(2026, 12, 9), new BigDecimal("2000.00"), "STIPENDIO"),
                        // A debit is money out whether or not the bank writes it with a minus.
                        tuple(LocalDate.of(2026, 12, 10), new BigDecimal("-12.50"), "Bonifico a Mario; Rossi"));
    }

    @Test
    void badRowsBecomeRowErrors() {
        String csv = "Estratto conto;;;;\n"
                + "Data contabile;Data valuta;Descrizione;Uscite;Entrate\n"
                + "31/02/2026;;DATA SBAGLIATA;5,00;\n"
                + "01/12/2026;;SENZA IMPORTO;;\n"
                + ";;SENZA DATA;5,00;\n"
                + "02/12/2026;;IMPORTO STRANO;abc;\n"
                + "03/12/2026;;ZERO;0,00;\n"
                + "04/12/2026;;TROPPI DECIMALI;1,234;\n"
                + "05/12/2026;;BUONA;7,00;\n";

        BankCsvParser.Result result = BankCsvParser.parse(csv, ITALIAN);

        assertThat(result.rows()).extracting(ParsedRow::description).containsExactly("BUONA");
        assertThat(result.errors()).extracting(RowError::row).containsExactly(3L, 4L, 5L, 6L, 7L, 8L);
        assertThat(result.errors().getFirst().message()).contains("31/02/2026").contains("dd/MM/yyyy");
        assertThat(result.rowsRead()).isEqualTo(7);
    }

    @Test
    void aMissingColumnRejectsTheFile() {
        assertThatThrownBy(() -> BankCsvParser.parse("Date,Text\n2026-01-01,x\n", BankPresets.REVOLUT))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Completed Date");
    }

    @Test
    void atMost20000Rows() {
        StringBuilder csv = new StringBuilder(REVOLUT_HEADER);
        String row = "CARD_PAYMENT,Current,2026-12-01 09:00:00,2026-12-01 09:00:00,Bar,-1.00,0.00,EUR,COMPLETED,1\n";
        csv.append(row.repeat(BankCsvParser.MAX_ROWS));
        assertThat(BankCsvParser.parse(csv.toString(), BankPresets.REVOLUT).rows())
                .hasSize(BankCsvParser.MAX_ROWS);

        csv.append(row);
        assertThatThrownBy(() -> BankCsvParser.parse(csv.toString(), BankPresets.REVOLUT))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("20000");
    }

    @Test
    void settingsNeedAValidDateFormatAndOneWayToReadTheAmount() {
        assertThatThrownBy(() -> BankCsvParser.validate(withAmounts("Importo", "Uscite", null, "dd/MM/yyyy")))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> BankCsvParser.validate(withAmounts(null, null, null, "dd/MM/yyyy")))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> BankCsvParser.validate(withAmounts("Importo", null, null, "dd/MM/yyyy {")))
                .isInstanceOf(BadRequestException.class);
        BankCsvParser.validate(withAmounts("Importo", null, null, "yyyy-MM-dd"));
        BankCsvParser.validate(withAmounts(null, null, "Entrate", "d.M.yy"));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "-10.00|.|-10.00",
                "1,234.56|.|1234.56",
                "€ 1.234,56|,|1234.56",
                "1.234,56-|,|-1234.56",
                "(12.50)|.|-12.50",
                "+7,5|,|7.5",
                "1 000,00 EUR|,|1000.00"
            })
    void readsAmounts(String text, char decimal, String expected) {
        assertThat(BankCsvParser.parseDecimal(text, decimal)).isEqualByComparingTo(expected);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                // A thousands separator must be followed by groups of exactly three digits.
                "12.50|,",
                "12,50|.",
                "1.2345,00|,",
                "1,23.45|.",
                "1.234.5|,",
                "12,5,0|,"
            })
    void aSeparatorInTheWrongPlaceIsNotAnAmount(String text, char decimal) {
        assertThatThrownBy(() -> BankCsvParser.parseDecimal(text, decimal))
                .isInstanceOf(BankCsvParser.RowException.class)
                .hasMessageContaining(text);
    }

    @Test
    void aDecimalPointReadWithACommaMappingIsARowError() {
        String csv = "Estratto conto;;;;\n"
                + "Data contabile;Data valuta;Descrizione;Uscite;Entrate\n"
                + "01/12/2026;;PUNTO;12.50;\n"
                + "02/12/2026;;MIGLIAIA;1.250,00;\n";

        BankCsvParser.Result result = BankCsvParser.parse(csv, ITALIAN);

        assertThat(result.errors()).extracting(RowError::row).containsExactly(3L);
        assertThat(result.rows()).extracting(ParsedRow::amount).containsExactly(new BigDecimal("-1250.00"));
    }

    @Test
    void invertSignComesBeforeTheFee() {
        // A card that writes spending as positive: invert first (20 out), then the fee takes 1 more out.
        MappingSettings card = new MappingSettings(
                ",",
                ".",
                "yyyy-MM-dd",
                1,
                "Date",
                "Amount",
                null,
                null,
                "Text",
                null,
                null,
                "Fee",
                null,
                null,
                null,
                null,
                null,
                true);
        String csv = "Date,Text,Amount,Fee\n" + "2026-12-01,Shop,20.00,1.00\n" + "2026-12-02,Refund,-5.00,0.50\n";

        assertThat(BankCsvParser.parse(csv, card).rows())
                .extracting(ParsedRow::amount)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("-21.00"), new BigDecimal("4.50"));
    }

    @Test
    void datePatternsWithLiteralsOrTimesWork() {
        assertThat(BankCsvParser.yearOfEraToYear("yyyy-MM-dd'T'HH:mm:ss")).isEqualTo("uuuu-MM-dd'T'HH:mm:ss");
        assertThat(BankCsvParser.yearOfEraToYear("dd/MM/yyyy 'by'")).isEqualTo("dd/MM/uuuu 'by'");
        BankCsvParser.validate(withAmounts("Importo", null, null, "yyyy-MM-dd'T'HH:mm:ss"));
        BankCsvParser.validate(withAmounts("Importo", null, null, "dd/MM/yyyy 'by'"));

        var dates = BankCsvParser.dateFormatter("yyyy-MM-dd'T'HH:mm:ss");
        assertThat(BankCsvParser.parseDate("2026-12-02T10:28:16", dates, "yyyy-MM-dd'T'HH:mm:ss"))
                .isEqualTo(LocalDate.of(2026, 12, 2));
        assertThatThrownBy(() -> BankCsvParser.parseDate("2026-12-02T25:00:00", dates, "yyyy-MM-dd'T'HH:mm:ss"))
                .isInstanceOf(BankCsvParser.RowException.class);
    }

    @Test
    void aPatternWithoutAFullDateIsRejectedAtSave() {
        for (String pattern : new String[] {"dd/MM", "MM/yyyy", "HH:mm", "yyyy"}) {
            assertThatThrownBy(() -> BankCsvParser.validate(withAmounts("Importo", null, null, pattern)))
                    .as(pattern)
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("full date");
        }
    }

    @Test
    void aDateThePatternCannotResolveIsARowErrorNotACrash() {
        // Saved before validation existed, or an unusual pattern: a row error, never a 500.
        var dates = BankCsvParser.dateFormatter("dd/MM");
        assertThatThrownBy(() -> BankCsvParser.parseDate("02/12", dates, "dd/MM"))
                .isInstanceOf(BankCsvParser.RowException.class)
                .hasMessageContaining("02/12");
    }

    @Test
    void readsTheBodyCappedAt5Mb() {
        assertThat(BankCsvParser.read(new ByteArrayInputStream("a,b\n".getBytes(StandardCharsets.UTF_8)), -1))
                .isEqualTo("a,b\n");
        // Refused from the Content-Length alone, before reading anything.
        InputStream unread = new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("must not be read");
            }
        };
        assertThatThrownBy(() -> BankCsvParser.read(unread, BankCsvParser.MAX_BYTES + 1L))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("5 MB");
        // No Content-Length (chunked): reading stops after 5 MB + 1 byte.
        InputStream endless = new InputStream() {
            long served;

            @Override
            public int read() {
                if (++served > BankCsvParser.MAX_BYTES + 1L) {
                    throw new AssertionError("read past the cap");
                }
                return 'a';
            }
        };
        assertThatThrownBy(() -> BankCsvParser.read(endless, -1))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("5 MB");
    }

    @Test
    void decodesUtf8OrFallsBackToWindows1252() {
        assertThat(BankCsvParser.decode("Caffè".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("Caffè");
        assertThat(BankCsvParser.decode("Caffè".getBytes(Charset.forName("windows-1252"))))
                .isEqualTo("Caffè");
        assertThatThrownBy(() -> BankCsvParser.decode(new byte[0])).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> BankCsvParser.decode(new byte[BankCsvParser.MAX_BYTES + 1]))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("5 MB");
    }

    private static MappingSettings withAmounts(String amount, String debit, String credit, String dateFormat) {
        return new MappingSettings(
                ",",
                ".",
                dateFormat,
                1,
                "Data",
                amount,
                debit,
                credit,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }
}
