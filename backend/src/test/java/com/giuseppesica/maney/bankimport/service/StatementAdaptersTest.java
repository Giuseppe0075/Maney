package com.giuseppesica.maney.bankimport.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.MappingSnapshot;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StatementAdaptersTest {

    private static final String REVOLUT_CSV = BankCsvParserTest.REVOLUT_HEADER
            + "CARD_PAYMENT,Current,2026-12-01 09:12:01,2026-12-02 10:28:16,Esselunga,-55.65,0.00,EUR,COMPLETED,944.35\n"
            + "TOPUP,Current,2026-12-04 08:00:00,2026-12-04 08:00:01,Apple Pay deposit,100.00,0.00,EUR,COMPLETED,1044.35\n";

    @ParameterizedTest
    @CsvSource({
        "trade-republic.csv,TRADE_REPUBLIC",
        "revolut-report-it.csv,REVOLUT_REPORT",
        "revolut-report-en.csv,REVOLUT_REPORT"
    })
    void eachFixtureIsRecognisedByExactlyOneFormat(String file, BankPreset format) {
        String text = Fixtures.statement(file);
        assertThat(StatementAdapters.BUILT_IN.stream().filter(a -> a.recognizes(text)))
                .extracting(StatementAdapter::format)
                .containsExactly(format);
        assertThat(StatementAdapters.detectOrFail(text).format()).isEqualTo(format);
    }

    @Test
    void theRevolutCsvExportIsRecognisedAndItsTopUpsAreTransfers() {
        assertThat(StatementAdapters.BUILT_IN.stream().filter(a -> a.recognizes(REVOLUT_CSV)))
                .extracting(StatementAdapter::format)
                .containsExactly(BankPreset.REVOLUT);
        Statement s = StatementAdapters.detectOrFail(REVOLUT_CSV).read(REVOLUT_CSV, Fixtures.account("EUR"));
        assertThat(s.rows())
                .extracting(StatementRow::amount, StatementRow::kindHint)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(new BigDecimal("-55.65"), null),
                        org.assertj.core.groups.Tuple.tuple(new BigDecimal("100.00"), StatementRow.KindHint.TRANSFER));
    }

    @Test
    void anUnknownFileIsA400() {
        assertThatThrownBy(() -> StatementAdapters.detectOrFail("Data;Importo\n01/12/2026;-1,00\n"))
                .isInstanceOfSatisfying(
                        BadRequestException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.STATEMENT_FORMAT_UNKNOWN));
        // Not a CSV at all says so.
        assertThatThrownBy(() -> StatementAdapters.detectOrFail("\"unclosed\n"))
                .isInstanceOfSatisfying(
                        BadRequestException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.CSV_INVALID));
    }

    @Test
    void anExplicitFormatThatDoesNotFitNamesTheOneTheFileLooksLike() {
        String report = Fixtures.statement("revolut-report-en.csv");
        assertThat(StatementAdapters.forPreset(BankPreset.REVOLUT_REPORT, report)
                        .format())
                .isEqualTo(BankPreset.REVOLUT_REPORT);
        assertThatThrownBy(() -> StatementAdapters.forPreset(BankPreset.TRADE_REPUBLIC, report))
                .isInstanceOfSatisfying(BadRequestException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.STATEMENT_FORMAT_MISMATCH);
                    assertThat(e.getProperties())
                            .containsEntry("format", "TRADE_REPUBLIC")
                            .containsEntry("detectedFormat", "REVOLUT_REPORT");
                    assertThat(e.getMessage()).contains("not a Trade Republic export: it looks like a Revolut report");
                });
        assertThatThrownBy(() -> StatementAdapters.forPreset(BankPreset.REVOLUT, "Date,Text\n2026-01-01,x\n"))
                .isInstanceOfSatisfying(BadRequestException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.STATEMENT_FORMAT_MISMATCH);
                    assertThat(e.getProperties()).doesNotContainKey("detectedFormat");
                });
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "5411|Grocery stores, supermarkets",
                "5812|Restaurants",
                "4121|Taxis and ride-hailing",
                " 742 |Veterinary services",
                "3010|Airlines",
                "3400|Car rental",
                "3700|Hotels and lodging"
            })
    void merchantCategoryCodesHaveLabels(String code, String label) {
        assertThat(MerchantCategories.label(code)).isEqualTo(label);
    }

    @ParameterizedTest
    @CsvSource(value = {"1234", "abcd", "54111", "''"})
    void unknownMerchantCategoryCodesHaveNone(String code) {
        assertThat(MerchantCategories.label(code)).isNull();
        assertThat(MerchantCategories.label(null)).isNull();
    }

    @Test
    void theFormatOfAnImportMadeWithASavedMappingIsGeneric() {
        assertThat(new MappingSnapshot(5L, "Banca", BankPreset.REVOLUT, BankPresets.REVOLUT).format())
                .isEqualTo(BankPreset.GENERIC);
        assertThat(new MappingSnapshot(5L, "Banca", null, BankPresets.REVOLUT).format())
                .isEqualTo(BankPreset.GENERIC);
        assertThat(new MappingSnapshot(null, "REVOLUT", BankPreset.REVOLUT, BankPresets.REVOLUT).format())
                .isEqualTo(BankPreset.REVOLUT);
        assertThat(new MappingSnapshot(null, "TRADE_REPUBLIC", BankPreset.TRADE_REPUBLIC, null).format())
                .isEqualTo(BankPreset.TRADE_REPUBLIC);
        assertThat(new MappingSnapshot(null, "x", null, null).format()).isEqualTo(BankPreset.GENERIC);
    }
}
