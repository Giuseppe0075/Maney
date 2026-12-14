package com.giuseppesica.maney.importer.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.RowIssue;
import com.giuseppesica.maney.importer.service.SheetCsvParser.RowException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVRecord;

/**
 * Reads the CSV of the sheet's "Storico Patrimonio" tab: a header {@code Date, Liquidity, <one column per instrument>,
 * Investment…, Invested, Gains, Total}, then one row per month ({@code MM/yyyy}) with Italian amounts such as
 * {@code € 1.004,34} or {@code -€ 3,00}. The instrument columns are those between {@code Liquidity} and the first
 * column whose header starts with {@code Investment}. The current month and later ones are skipped with a warning:
 * their values are not month-end values yet.
 */
final class NetWorthSheetParser {

    /** One month's figures; {@code values} aligns with {@link Result#columns()}. */
    record Month(
            long row,
            YearMonth month,
            BigDecimal liquidity,
            BigDecimal investments,
            BigDecimal invested,
            BigDecimal total,
            List<BigDecimal> values) {}

    /** {@code monthsRead} counts every month row, the skipped ones included. */
    record Result(
            List<String> columns, List<Month> months, int monthsRead, List<RowIssue> errors, List<RowIssue> warnings) {}

    private static final int HEADER_SEARCH_ROWS = 10;
    private static final int AMOUNT_SCALE = 4;
    /** {@code net_worth_reference} amounts are {@code numeric(19, 4)}. */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("1E15");

    private static final DateTimeFormatter MONTH =
            DateTimeFormatter.ofPattern("M/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern THOUSANDS_ONLY = Pattern.compile("\\d{1,3}(\\.\\d{3})+");

    private NetWorthSheetParser() {}

    static Result parse(String csv, YearMonth current) {
        List<CSVRecord> records = TradeSheetParser.read(csv);
        int headerIndex = findHeader(records);
        Columns c = Columns.of(records.get(headerIndex));
        List<String> headers = new ArrayList<>();
        records.get(headerIndex).forEach(h -> headers.add(h.trim()));
        List<String> columns = c.instruments.stream().map(i -> headers.get(i)).toList();
        String investmentHeader = headers.get(c.investments);

        List<Month> months = new ArrayList<>();
        List<RowIssue> errors = new ArrayList<>();
        List<RowIssue> warnings = new ArrayList<>();
        Set<YearMonth> seen = new HashSet<>();
        int read = 0;
        for (CSVRecord record : records.subList(headerIndex + 1, records.size())) {
            long row = record.getRecordNumber();
            String dateCell = TradeSheetParser.cell(record, c.date);
            if (dateCell.isEmpty()) {
                continue;
            }
            read++;
            YearMonth month;
            try {
                month = YearMonth.parse(dateCell, MONTH);
            } catch (DateTimeParseException e) {
                errors.add(new RowIssue(row, "\"" + dateCell + "\" is not a month like 01/2024"));
                continue;
            }
            if (!seen.add(month)) {
                errors.add(new RowIssue(row, "The month " + format(month) + " is listed twice"));
                continue;
            }
            if (month.equals(current)) {
                warnings.add(new RowIssue(
                        row, format(month) + " is skipped: the current month has no month-end values yet"));
                continue;
            }
            if (month.isAfter(current)) {
                warnings.add(new RowIssue(row, format(month) + " is skipped: it is a future month"));
                continue;
            }
            try {
                List<BigDecimal> values = new ArrayList<>();
                for (int i = 0; i < c.instruments.size(); i++) {
                    values.add(optionalAmount(TradeSheetParser.cell(record, c.instruments.get(i)), columns.get(i)));
                }
                months.add(new Month(
                        row,
                        month,
                        amount(record, c.liquidity, "Liquidity"),
                        amount(record, c.investments, investmentHeader),
                        amount(record, c.invested, "Invested"),
                        amount(record, c.total, "Total"),
                        List.copyOf(values)));
            } catch (RowException e) {
                errors.add(new RowIssue(row, e.getMessage()));
            }
        }
        return new Result(columns, months, read, errors, warnings);
    }

    static String format(YearMonth month) {
        return "%02d/%d".formatted(month.getMonthValue(), month.getYear());
    }

    private static BigDecimal amount(CSVRecord record, int column, String name) {
        String value = TradeSheetParser.cell(record, column);
        if (value.isEmpty()) {
            throw new RowException("\"" + name + "\" is empty");
        }
        return parseAmount(value, name);
    }

    /** An instrument cell: empty or "-" means nothing held. */
    private static BigDecimal optionalAmount(String value, String name) {
        return value.isEmpty() || value.equals("-") ? BigDecimal.ZERO : parseAmount(value, name);
    }

    /** {@code € 1.004,34}, {@code -€ 3,00}, {@code € -3,00}, {@code 1004.34}; up to 4 decimals are kept. */
    static BigDecimal parseAmount(String value, String name) {
        String s = value.replace("€", "").replace(" ", "").replace(" ", "").trim();
        if (!s.contains(",") && THOUSANDS_ONLY.matcher(s.replace("-", "")).matches()) {
            s = s.replace(".", "");
        }
        BigDecimal amount = TradeSheetParser.parseDecimal(s, name);
        if (amount.abs().compareTo(MAX_AMOUNT) >= 0) {
            throw new RowException("\"" + value + "\" in \"" + name + "\" is too large");
        }
        return amount.scale() > AMOUNT_SCALE ? amount.setScale(AMOUNT_SCALE, RoundingMode.HALF_EVEN) : amount;
    }

    private static int findHeader(List<CSVRecord> records) {
        for (int i = 0; i < Math.min(HEADER_SEARCH_ROWS, records.size()); i++) {
            Columns c = Columns.of(records.get(i));
            if (c.date >= 0 && c.liquidity >= 0 && c.investments >= 0) {
                if (c.invested < 0 || c.total < 0) {
                    throw new BadRequestException("The \"Storico Patrimonio\" header has no "
                            + (c.invested < 0 ? "\"Invested\"" : "\"Total\"") + " column after \"Investment…\"");
                }
                return i;
            }
        }
        throw new BadRequestException("This is not the \"Storico Patrimonio\" tab: the header Date, Liquidity, <one"
                + " column per instrument>, Investment…, Invested, Gains, Total was not found in the first rows");
    }

    /** Column indexes; -1 when absent. */
    private record Columns(
            int date, int liquidity, List<Integer> instruments, int investments, int invested, int total) {

        static Columns of(CSVRecord header) {
            List<String> names = new ArrayList<>();
            header.forEach(h -> names.add(h.replace("﻿", "").trim().toLowerCase(Locale.ROOT)));
            int date = indexFrom(names, 0, n -> n.equals("date") || n.equals("data"));
            int liquidity = indexFrom(names, date + 1, n -> n.equals("liquidity") || n.equals("liquidità"));
            int investments = liquidity < 0 ? -1 : indexFrom(names, liquidity + 1, n -> n.startsWith("investment"));
            List<Integer> instruments = new ArrayList<>();
            if (investments >= 0) {
                for (int i = liquidity + 1; i < investments; i++) {
                    if (!names.get(i).isEmpty()) {
                        instruments.add(i);
                    }
                }
            }
            int after = investments < 0 ? names.size() : investments + 1;
            return new Columns(
                    date,
                    liquidity,
                    instruments,
                    investments,
                    indexFrom(names, after, n -> n.equals("invested")),
                    indexFrom(names, after, n -> n.equals("total")));
        }

        private static int indexFrom(List<String> names, int from, Predicate<String> match) {
            if (from < 0) {
                return -1;
            }
            for (int i = from; i < names.size(); i++) {
                if (match.test(names.get(i))) {
                    return i;
                }
            }
            return -1;
        }
    }
}
