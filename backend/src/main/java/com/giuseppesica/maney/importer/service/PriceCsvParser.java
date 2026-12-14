package com.giuseppesica.maney.importer.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.RowIssue;
import com.giuseppesica.maney.importer.service.SheetCsvParser.RowException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.commons.csv.CSVRecord;

/**
 * Reads a manual price-history CSV: a header row {@code isin,date,close[,currency]} (any order, comma or semicolon
 * separator), then one close per row. Dates are ISO ({@code 2024-03-28}) or Italian ({@code 28/03/2024}); closes use a
 * decimal point or comma. Checks that need the database (instrument exists, duplicates, past dates) are left to the
 * service.
 */
final class PriceCsvParser {

    /** {@code currency} is null when the row leaves it to the instrument's currency. */
    record Row(long row, String isin, LocalDate date, BigDecimal close, String currency) {}

    record Result(List<Row> rows, List<RowIssue> errors, int rowsRead) {}

    static final int MAX_ROWS = 100_000;
    static final int MAX_CLOSE_DECIMALS = 6;
    /** {@code instrument_price_daily.close} is {@code numeric(19, 6)}: at most 13 integer digits. */
    private static final BigDecimal MAX_CLOSE = new BigDecimal("1E13");

    private PriceCsvParser() {}

    static Result parse(String csv) {
        List<CSVRecord> records = TradeSheetParser.read(csv);
        int headerIndex = firstNonBlank(records);
        Columns c = Columns.of(records.get(headerIndex));
        if (c.isin < 0 || c.date < 0 || c.close < 0) {
            throw new BadRequestException(
                    "The first row must be the header isin,date,close (currency is optional), comma or semicolon"
                            + " separated");
        }
        List<Row> rows = new ArrayList<>();
        List<RowIssue> errors = new ArrayList<>();
        int read = 0;
        for (CSVRecord record : records.subList(headerIndex + 1, records.size())) {
            if (isBlank(record)) {
                continue;
            }
            if (++read > MAX_ROWS) {
                throw new BadRequestException("The file has more than " + MAX_ROWS + " rows: split it");
            }
            try {
                rows.add(toRow(record, c));
            } catch (RowException e) {
                errors.add(new RowIssue(record.getRecordNumber(), e.getMessage()));
            }
        }
        return new Result(rows, errors, read);
    }

    private static Row toRow(CSVRecord record, Columns c) {
        String isin =
                TradeSheetParser.cell(record, c.isin).toUpperCase(Locale.ROOT).replace(" ", "");
        if (isin.isEmpty()) {
            throw new RowException("The ISIN is empty");
        }
        String dateCell = TradeSheetParser.cell(record, c.date);
        if (dateCell.isEmpty()) {
            throw new RowException("The date is empty");
        }
        LocalDate date;
        try {
            date = SheetCsvParser.parseDate(dateCell);
        } catch (RowException e) {
            throw new RowException("\"" + dateCell + "\" is not a date like 2024-03-28 or 28/03/2024");
        }
        String closeCell = TradeSheetParser.cell(record, c.close);
        if (closeCell.isEmpty()) {
            throw new RowException("The close is empty");
        }
        BigDecimal close = TradeSheetParser.parseDecimal(closeCell, "close");
        if (close.signum() <= 0) {
            throw new RowException("The close must be greater than zero");
        }
        if (close.stripTrailingZeros().scale() > MAX_CLOSE_DECIMALS) {
            throw new RowException("The close has more than " + MAX_CLOSE_DECIMALS + " decimals");
        }
        if (close.compareTo(MAX_CLOSE) >= 0) {
            throw new RowException("The close is too large");
        }
        String currency = TradeSheetParser.cell(record, c.currency).toUpperCase(Locale.ROOT);
        if (!currency.isEmpty() && !currency.matches("[A-Z]{3}")) {
            throw new RowException("\"" + currency + "\" is not a currency code like EUR");
        }
        return new Row(record.getRecordNumber(), isin, date, close, currency.isEmpty() ? null : currency);
    }

    private static int firstNonBlank(List<CSVRecord> records) {
        for (int i = 0; i < records.size(); i++) {
            if (!isBlank(records.get(i))) {
                return i;
            }
        }
        throw new BadRequestException("The file is empty");
    }

    private static boolean isBlank(CSVRecord record) {
        for (String value : record) {
            if (!value.isBlank()) {
                return false;
            }
        }
        return true;
    }

    /** Column indexes; -1 when absent. */
    private record Columns(int isin, int date, int close, int currency) {

        static Columns of(CSVRecord header) {
            List<String> names = new ArrayList<>();
            header.forEach(h -> names.add(h.replace("﻿", "").trim().toLowerCase(Locale.ROOT)));
            return new Columns(
                    names.indexOf("isin"), names.indexOf("date"), names.indexOf("close"), names.indexOf("currency"));
        }
    }
}
