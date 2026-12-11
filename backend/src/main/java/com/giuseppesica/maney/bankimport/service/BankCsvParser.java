package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.MappingSettings;
import com.giuseppesica.maney.bankimport.model.RowError;
import com.giuseppesica.maney.common.exception.BadRequestException;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/** Reads a bank CSV with a {@link MappingSettings}. Rows that cannot be read become row errors, not failures. */
public final class BankCsvParser {

    public static final int MAX_ROWS = 20_000;
    public static final int MAX_BYTES = 5 * 1024 * 1024;

    private static final Pattern CURRENCY_CODE = Pattern.compile("[A-Z]{3}");
    private static final Pattern NOISE = Pattern.compile("[\\s\\u00A0\\u202F'€$£]|EUR|USD|GBP|CHF");
    private static final int MAX_DECIMALS = 2;

    public record ParsedRow(
            long row,
            LocalDate date,
            BigDecimal amount,
            String currency,
            String description,
            String counterparty,
            String externalId,
            BigDecimal balance) {}

    /**
     * {@code rowsRead} counts the non-blank data rows, {@code rowsSkipped} those left out for their state; every other
     * row is either in {@code rows} or in {@code errors}.
     */
    public record Result(List<ParsedRow> rows, List<RowError> errors, int rowsRead, int rowsSkipped) {}

    static final class RowException extends RuntimeException {
        RowException(String message) {
            super(message);
        }
    }

    private BankCsvParser() {}

    /**
     * The file's text: UTF-8 when it is valid UTF-8, otherwise Windows-1252 (what older Italian bank exports use).
     *
     * @throws BadRequestException if the file is empty or larger than 5 MB
     */
    public static String decode(byte[] content) {
        if (content == null || content.length == 0) {
            throw new BadRequestException("The file is empty");
        }
        if (content.length > MAX_BYTES) {
            throw new BadRequestException("The file is too large (at most 5 MB)");
        }
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString();
        } catch (CharacterCodingException e) {
            return new String(content, Charset.forName("windows-1252"));
        }
    }

    /**
     * Checks that the settings can read a file: a valid date pattern and either an amount column or debit/credit
     * columns.
     *
     * @throws BadRequestException if they cannot
     */
    public static void validate(MappingSettings s) {
        dateFormatter(s.dateFormat());
        boolean amount = present(s.amountColumn());
        boolean split = present(s.debitColumn()) || present(s.creditColumn());
        if (amount == split) {
            throw new BadRequestException("Map either the amount column or the debit/credit columns");
        }
    }

    public static Result parse(String csv, MappingSettings s) {
        validate(s);
        List<CSVRecord> records = read(csv, s.delimiter().charAt(0));
        int headerIndex = s.headerRowOrDefault() - 1;
        if (headerIndex >= records.size()) {
            throw new BadRequestException("The file has no row " + s.headerRowOrDefault() + " for the header");
        }
        if (records.size() - headerIndex - 1 > MAX_ROWS) {
            throw new BadRequestException("The file has too many rows (at most " + MAX_ROWS + ")");
        }
        Map<String, Integer> columns = columns(records.get(headerIndex));
        requireColumns(s, columns);
        DateTimeFormatter dates = dateFormatter(s.dateFormat());
        char decimal = s.decimalSeparator().charAt(0);
        Set<String> skip = upper(s.skipStatesOrEmpty());
        Set<String> keep = upper(s.keepStatesOrEmpty());

        List<ParsedRow> rows = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        int read = 0;
        int skipped = 0;
        for (CSVRecord record : records.subList(headerIndex + 1, records.size())) {
            Cells cells = new Cells(record, columns);
            if (cells.isBlank()) {
                continue;
            }
            read++;
            if (present(s.stateColumn())) {
                String state = cells.get(s.stateColumn()).toUpperCase(Locale.ROOT);
                if (skip.contains(state) || (!keep.isEmpty() && !keep.contains(state))) {
                    skipped++;
                    continue;
                }
            }
            try {
                rows.add(toRow(record.getRecordNumber(), cells, s, dates, decimal));
            } catch (RowException e) {
                errors.add(new RowError(record.getRecordNumber(), e.getMessage()));
            }
        }
        return new Result(rows, errors, read, skipped);
    }

    private static ParsedRow toRow(long row, Cells cells, MappingSettings s, DateTimeFormatter dates, char decimal) {
        LocalDate date = parseDate(cells.get(s.dateColumn()), dates, s.dateFormat());
        BigDecimal amount;
        if (present(s.amountColumn())) {
            String text = cells.get(s.amountColumn());
            if (text.isEmpty()) {
                throw new RowException("The amount is empty");
            }
            amount = parseDecimal(text, decimal);
        } else {
            String debit = present(s.debitColumn()) ? cells.get(s.debitColumn()) : "";
            String credit = present(s.creditColumn()) ? cells.get(s.creditColumn()) : "";
            if (debit.isEmpty() && credit.isEmpty()) {
                throw new RowException("Neither the debit nor the credit is set");
            }
            BigDecimal out = debit.isEmpty()
                    ? BigDecimal.ZERO
                    : parseDecimal(debit, decimal).abs();
            BigDecimal in = credit.isEmpty()
                    ? BigDecimal.ZERO
                    : parseDecimal(credit, decimal).abs();
            amount = in.subtract(out);
        }
        if (present(s.feeColumn())) {
            String fee = cells.get(s.feeColumn());
            if (!fee.isEmpty()) {
                // A charged fee is positive and makes the movement more negative.
                amount = amount.subtract(parseDecimal(fee, decimal));
            }
        }
        if (Boolean.TRUE.equals(s.invertSign())) {
            amount = amount.negate();
        }
        if (amount.signum() == 0) {
            throw new RowException("The amount is zero");
        }
        if (amount.stripTrailingZeros().scale() > MAX_DECIMALS) {
            throw new RowException("The amount " + amount.toPlainString() + " has more than two decimals");
        }
        String currency = null;
        if (present(s.currencyColumn())) {
            currency = cells.get(s.currencyColumn()).toUpperCase(Locale.ROOT);
            if (currency.isEmpty()) {
                currency = null;
            } else if (!CURRENCY_CODE.matcher(currency).matches()) {
                throw new RowException("\"" + currency + "\" is not a currency code like EUR");
            }
        }
        BigDecimal balance = null;
        if (present(s.balanceColumn())) {
            String text = cells.get(s.balanceColumn());
            if (!text.isEmpty()) {
                try {
                    balance = parseDecimal(text, decimal);
                } catch (RowException e) {
                    balance = null; // only used for the reconciliation hint
                }
            }
        }
        return new ParsedRow(
                row,
                date,
                amount,
                currency,
                optional(cells, s.descriptionColumn(), 500),
                optional(cells, s.counterpartyColumn(), 255),
                optional(cells, s.externalIdColumn(), 100),
                balance);
    }

    static LocalDate parseDate(String value, DateTimeFormatter dates, String pattern) {
        if (value.isEmpty()) {
            throw new RowException("The date is empty");
        }
        try {
            return LocalDate.from(dates.parse(value));
        } catch (DateTimeParseException e) {
            throw new RowException("\"" + value + "\" is not a date like " + pattern);
        }
    }

    /**
     * Reads {@code 1.004,34} (decimal comma) or {@code 1,004.34} (decimal point), with an optional currency sign, a
     * leading or trailing minus, or parentheses for a negative amount.
     */
    static BigDecimal parseDecimal(String value, char decimalSeparator) {
        String s = NOISE.matcher(value).replaceAll("");
        boolean negative = false;
        if (s.startsWith("(") && s.endsWith(")")) {
            negative = true;
            s = s.substring(1, s.length() - 1);
        }
        if (s.endsWith("-")) {
            negative = !negative;
            s = s.substring(0, s.length() - 1);
        }
        s = decimalSeparator == ',' ? s.replace(".", "").replace(',', '.') : s.replace(",", "");
        try {
            BigDecimal number = new BigDecimal(s);
            return negative ? number.negate() : number;
        } catch (NumberFormatException e) {
            throw new RowException("\"" + value + "\" is not an amount");
        }
    }

    static DateTimeFormatter dateFormatter(String pattern) {
        try {
            // STRICT rejects 31/02; it needs "u" (proleptic year) instead of "y" (year of era).
            String strict = pattern.indexOf('\'') >= 0 ? pattern : pattern.replace('y', 'u');
            return DateTimeFormatter.ofPattern(strict, Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("\"" + pattern + "\" is not a valid date format: " + e.getMessage());
        }
    }

    private static List<CSVRecord> read(String csv, char delimiter) {
        String text = csv.startsWith("﻿") ? csv.substring(1) : csv;
        CSVFormat format = CSVFormat.DEFAULT
                .builder()
                .setDelimiter(delimiter)
                .setIgnoreEmptyLines(true)
                .get();
        try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
            List<CSVRecord> records = parser.getRecords();
            if (records.isEmpty()) {
                throw new BadRequestException("The file is empty");
            }
            return records;
        } catch (IOException | UncheckedIOException e) {
            throw new BadRequestException("The file is not a valid CSV: " + e.getMessage());
        }
    }

    /** Lower-case header name to column index; the first column with a name wins. */
    private static Map<String, Integer> columns(CSVRecord header) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String name = key(header.get(i));
            if (!name.isEmpty()) {
                columns.putIfAbsent(name, i);
            }
        }
        return columns;
    }

    private static void requireColumns(MappingSettings s, Map<String, Integer> columns) {
        List<String> missing = new ArrayList<>();
        for (String column : new String[] {
            s.dateColumn(),
            s.amountColumn(),
            s.debitColumn(),
            s.creditColumn(),
            s.descriptionColumn(),
            s.counterpartyColumn(),
            s.currencyColumn(),
            s.feeColumn(),
            s.stateColumn(),
            s.externalIdColumn(),
            s.balanceColumn()
        }) {
            if (present(column) && !columns.containsKey(key(column))) {
                missing.add(column);
            }
        }
        if (!missing.isEmpty()) {
            throw new BadRequestException(
                    "The file has no column " + String.join(", ", missing) + ": check the mapping or the header row");
        }
    }

    private static String optional(Cells cells, String column, int maxLength) {
        if (!present(column)) {
            return null;
        }
        String value = cells.get(column);
        if (value.isEmpty()) {
            return null;
        }
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private static Set<String> upper(List<String> values) {
        return values.stream().map(v -> v.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    private static boolean present(String column) {
        return column != null && !column.isBlank();
    }

    private static String key(String name) {
        String trimmed = name.trim();
        if (trimmed.startsWith("﻿")) {
            trimmed = trimmed.substring(1).trim();
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private record Cells(CSVRecord record, Map<String, Integer> columns) {

        String get(String column) {
            Integer index = columns.get(key(column));
            return index == null || index >= record.size()
                    ? ""
                    : record.get(index).trim();
        }

        boolean isBlank() {
            for (String value : record) {
                if (!value.isBlank()) {
                    return false;
                }
            }
            return true;
        }
    }
}
