package com.giuseppesica.maney.importer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TradeSheetParserTest {

    // Same layout as the sheet's export: two empty rows, the header, trades left, instrument list right.
    private static final String CSV = """
            ,,,,,,,,,,,,,,,,,,
            ,,,,,,,,,,,,,,,,,,
            Data,Ticker,Quantità,Prezzo d'acquisto,Commissioni,Valore di carico,Totale,,Ticker,Valuta,Asset,Prezzo - Metodo 1 (G. Finance),Prezzo - Metodo 2 (ISIN),Prezzo - Metodo 3 (URL),Tassazione,Quantità,Prezzo attuale,Helper 1,Helper 2
            03/02/2025,World Fund,"10,5","€ 19,05","€ 0,00","€ 200,00","€ 200,00",,World Fund ,EUR,Stock,AMS:WRLD,IE00B4L5Y983,,"26,0%","10,5","€ 20,00",-,-
            04/02/2025,UK Fund,"45,363817","€ 4,41","€ 1,50","€ 200,00","€ 201,50",,UK Fund,GBP,Stock,LON:UKF,IE000VAHT5T0,,"26,0%",,,,
            05/02/2025,Gold,"2","€ 50,00","€ 0,00","€ 100,00","€ 100,00",,Gold,EUR,Materie Prime,,IE00B4ND3602,,"12,5%",,,,
            06/02/2025,World Fund,"-3","€ 21,00","€ 1,00","€ 63,00","€ 62,00",,,,,,,,,,,,
            07/02/2025,Missing,"1","€ 1,00","€ 0,00","€ 1,00","€ 1,00",,,,,,,,,,,,
            31/02/2025,Gold,"1","€ 1,00","€ 0,00","€ 1,00","€ 1,00",,,,,,,,,,,,
            ,,,,,,,,,,,,,,,,,,
            """;

    @Test
    void readsInstrumentList() {
        var result = TradeSheetParser.parse(CSV);

        assertThat(result.instruments()).hasSize(3);
        var world = result.instruments().get("world fund");
        assertThat(world.isin()).isEqualTo("IE00B4L5Y983");
        assertThat(world.symbol()).isEqualTo("WRLD.AS");
        assertThat(world.currency()).isEqualTo("EUR");
        assertThat(world.assetClass()).isEqualTo(AssetClass.EQUITY);
        assertThat(world.taxRate()).isEqualByComparingTo("0.26");
        var gold = result.instruments().get("gold");
        assertThat(gold.symbol()).isNull();
        assertThat(gold.assetClass()).isEqualTo(AssetClass.COMMODITY);
        assertThat(gold.taxRate()).isEqualByComparingTo("0.125");
        // No ticker is fine: prices come by ISIN.
        assertThat(result.warnings()).noneMatch(w -> w.message().contains("Gold"));
    }

    @Test
    void readsBuysWithAmountWithoutFees() {
        var trades = TradeSheetParser.parse(CSV).trades();

        var first = trades.getFirst();
        assertThat(first.row()).isEqualTo(4);
        assertThat(first.date()).isEqualTo(LocalDate.of(2025, 2, 3));
        assertThat(first.sell()).isFalse();
        assertThat(first.quantity()).isEqualByComparingTo("10.5");
        assertThat(first.amount()).isEqualByComparingTo("200.00");
        assertThat(first.fees()).isEqualByComparingTo("0");

        var withFees = trades.get(1);
        assertThat(withFees.quantity()).isEqualByComparingTo("45.363817");
        assertThat(withFees.amount()).isEqualByComparingTo("200.00");
        assertThat(withFees.fees()).isEqualByComparingTo("1.50");
    }

    @Test
    void negativeQuantityIsASellAndIsFlagged() {
        var result = TradeSheetParser.parse(CSV);
        var sell = result.trades().get(3);

        assertThat(sell.sell()).isTrue();
        assertThat(sell.quantity()).isEqualByComparingTo("3");
        assertThat(sell.amount()).isEqualByComparingTo("63.00");
        assertThat(sell.fees()).isEqualByComparingTo("1.00");
        assertThat(result.warnings()).anyMatch(w -> w.row() == 7 && w.message().startsWith("Sell"));
    }

    @Test
    void reportsUnknownInstrumentsAndBadDatesPerRow() {
        var result = TradeSheetParser.parse(CSV);

        assertThat(result.trades()).hasSize(4);
        assertThat(result.errors()).extracting(e -> e.row()).containsExactly(8L, 9L);
        assertThat(result.errors().getFirst().message()).contains("Missing");
    }

    @Test
    void identicalRowsHaveTheSameContent() {
        var trades = TradeSheetParser.parse(CSV).trades();
        var again = TradeSheetParser.parse(CSV).trades();

        assertThat(trades.getFirst().content()).isEqualTo(again.getFirst().content());
        assertThat(trades.getFirst().content()).isNotEqualTo(trades.get(1).content());
    }

    @Test
    void semicolonExportsWork() {
        String csv = """
                Data;Ticker;Quantità;Prezzo d'acquisto;Commissioni;Valore di carico;Totale;;Ticker;Valuta;Asset;Prezzo - Metodo 1 (G. Finance);Prezzo - Metodo 2 (ISIN);Tassazione
                03/02/2025;World;1,5;€ 10,00;€ 0,00;€ 15,00;€ 15,00;;World;EUR;Stock;ETR:WLD;IE00B4L5Y983;26,0%
                """;

        var result = TradeSheetParser.parse(csv);

        assertThat(result.errors()).isEmpty();
        assertThat(result.trades()).singleElement().satisfies(t -> {
            assertThat(t.quantity()).isEqualByComparingTo("1.5");
            assertThat(t.amount()).isEqualByComparingTo("15.00");
        });
        assertThat(result.instruments().get("world").symbol()).isEqualTo("WLD.DE");
    }

    @Test
    void rejectsAnotherTab() {
        assertThatThrownBy(() -> TradeSheetParser.parse("Data,Importo,Da,A\n01/01/2025,1,X,\n"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Log Transazioni");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "AMS:IWDA|IWDA.AS",
                "LON:VALL|VALL.L",
                "BIT:SWDA|SWDA.MI",
                "EPA:CW8|CW8.PA",
                "NYSE:X|",
                "|",
                "IWDA|"
            })
    void mapsGoogleFinanceSymbols(String google, String yahoo) {
        assertThat(TradeSheetParser.yahooSymbol(google == null ? "" : google)).isEqualTo(yahoo);
    }

    @Test
    void parsesItalianDecimalsWithManyDigits() {
        assertThat(TradeSheetParser.parseDecimal("-1.234,567891", "x")).isEqualTo(new BigDecimal("-1234.567891"));
        assertThat(TradeSheetParser.parseDecimal("2.5", "x")).isEqualTo(new BigDecimal("2.5"));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "1.234,56|1234.56",
                "1,234.56|1234.56",
                "45,363817|45.363817",
                "4.41|4.41",
                "€1,004.34|1004.34",
                "-€ 3,00|-3.00",
                "1.234.567,89|1234567.89",
                "1,234,567.89|1234567.89"
            })
    void readsItalianAndEnglishSeparators(String value, String expected) {
        assertThat(TradeSheetParser.parseDecimal(value, "x")).isEqualTo(new BigDecimal(expected));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {"1.234.56", "1,234,56", "1.234,56,7", "1,234.5.6"})
    void aRepeatedDecimalSeparatorIsARowError(String value) {
        assertThatThrownBy(() -> TradeSheetParser.parseDecimal(value, "x"))
                .isInstanceOf(SheetCsvParser.RowException.class)
                .hasMessageContaining("appears more than once");
    }
}
