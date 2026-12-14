package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.MappingSettings;
import com.giuseppesica.maney.bankimport.model.RowError;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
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

    private static final String BOM = "﻿";
    private static final Pattern CURRENCY_CODE = Pattern.compile("[A-Z]{3}");
    private static final Pattern NOISE = Pattern.compile("[\\s\\u00A0\\u202F'€$£]|EUR|USD|GBP|CHF");
    private static final Pattern DOT_GROUPS = Pattern.compile("\\d{1,3}(\\.\\d{3})+");
    private static final Pattern COMMA_GROUPS = Pattern.compile("\\d{1,3}(,\\d{3})+");
    private static final int MAX_DECIMALS = 2;
    private static final ZonedDateTime SAMPLE_DATE =
            ZonedDateTime.of(2026, 12, 28, 23, 59, 58, 0, ZoneId.of("Europe/Rome"));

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
     * Reads the uploaded file without ever holding more than 5 MB + 1 byte: a declared length over 5 MB is refused
     * before reading. See {@link #decode(byte[])}.
     *
     * @param declaredLength the request's Content-Length, or -1 if unknown
     */
    public static String read(InputStream in, long declaredLength) {
        if (declaredLength > MAX_BYTES) {
            throw tooLarge();
        }
        try {
            return decode(in.readNBytes(MAX_BYTES + 1));
        } catch (IOException e) {
            throw new BadRequestException(ErrorCode.CSV_UNREADABLE, "The file could not be read");
        }
    }

    /**
     * The file's text: UTF-8 when it is valid UTF-8, otherwise Windows-1252 (what older Italian bank exports use).
     *
     * @throws BadRequestException if the file is empty or larger than 5 MB
     */
    public static String decode(byte[] content) {
        if (content == null || content.length == 0) {
            throw new BadRequestException(ErrorCode.CSV_EMPTY, "The file is empty");
        }
        if (content.length > MAX_BYTES) {
            throw tooLarge();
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

    private static BadRequestException tooLarge() {
        return new BadRequestException(
                ErrorCode.CSV_TOO_LARGE, "The file is too large (at most 5 MB)", Map.of("maxBytes", MAX_BYTES));
    }

    /**
     * Checks that the settings can read a file: a date pattern that yields a full date and either an amount column or
     * debit/credit columns.
     *
     * @throws BadRequestException if they cannot
     */
    public static void validate(MappingSettings s) {
        requireFullDate(s.dateFormat(), dateFormatter(s.dateFormat()));
        boolean amount = present(s.amountColumn());
        boolean split = present(s.debitColumn()) || present(s.creditColumn());
        if (amount == split) {
            throw new BadRequestException(
                    ErrorCode.MAPPING_AMOUNT_COLUMNS, "Map either the amount column or the debit/credit columns");
        }
    }

    public static Result parse(String csv, MappingSettings s) {
        validate(s);
        List<CSVRecord> records = read(csv, s.delimiter().charAt(0));
        int headerIndex = s.headerRowOrDefault() - 1;
        if (headerIndex >= records.size()) {
            throw new BadRequestException(
                    ErrorCode.CSV_NO_HEADER_ROW,
                    "The file has no row " + s.headerRowOrDefault() + " for the header",
                    Map.of("headerRow", s.headerRowOrDefault()));
        }
        if (records.size() - headerIndex - 1 > MAX_ROWS) {
            throw new BadRequestException(
                    ErrorCode.CSV_TOO_MANY_ROWS,
                    "The file has too many rows (at most " + MAX_ROWS + ")",
                    Map.of("maxRows", MAX_ROWS));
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
        // The sign is fixed first, so a charged fee (positive) always makes the movement more negative.
        if (Boolean.TRUE.equals(s.invertSign())) {
            amount = amount.negate();
        }
        if (present(s.feeColumn())) {
            String fee = cells.get(s.feeColumn());
            if (!fee.isEmpty()) {
                amount = amount.subtract(parseDecimal(fee, decimal));
            }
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
        } catch (DateTimeException e) {
            throw new RowException("\"" + value + "\" is not a date like " + pattern);
        }
    }

    /** Formats a sample date-time with the pattern and reads it back: the pattern must give back that date. */
    private static void requireFullDate(String pattern, DateTimeFormatter formatter) {
        boolean ok;
        try {
            ok = LocalDate.from(formatter.parse(formatter.format(SAMPLE_DATE))).equals(SAMPLE_DATE.toLocalDate());
        } catch (DateTimeException e) {
            ok = false;
        }
        if (!ok) {
            throw new BadRequestException(
                    ErrorCode.MAPPING_INVALID_DATE_PATTERN,
                    "The date format \"" + pattern + "\" does not give a full date (day, month and year)");
        }
    }

    /**
     * Reads {@code 1.004,34} (decimal comma) or {@code 1,004.34} (decimal point), with an optional currency sign, a
     * leading or trailing minus, or parentheses for a negative amount. A thousands separator is accepted only before
     * groups of exactly three digits, so {@code 12.50} read with a decimal comma is an error, not 1250.
     */
    static BigDecimal parseDecimal(String value, char decimalSeparator) {
        char thousands = decimalSeparator == ',' ? '.' : ',';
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
        if (s.startsWith("-") || s.startsWith("+")) {
            negative ^= s.charAt(0) == '-';
            s = s.substring(1);
        }
        int point = s.indexOf(decimalSeparator);
        String integer = point < 0 ? s : s.substring(0, point);
        String fraction = point < 0 ? "" : s.substring(point + 1);
        boolean grouped = integer.indexOf(thousands) >= 0;
        Pattern groups = thousands == '.' ? DOT_GROUPS : COMMA_GROUPS;
        if ((grouped && !groups.matcher(integer).matches())
                || fraction.indexOf(thousands) >= 0
                || fraction.indexOf(decimalSeparator) >= 0) {
            throw new RowException("\"" + value + "\" is not an amount with "
                    + (decimalSeparator == ','
                            ? "a decimal comma (like 1.234,56)"
                            : "a decimal point (like 1,234.56)"));
        }
        String plain = integer.replace(String.valueOf(thousands), "") + (point < 0 ? "" : "." + fraction);
        try {
            BigDecimal number = new BigDecimal(plain);
            if (number.signum() < 0 || plain.startsWith("+")) {
                throw new NumberFormatException("sign inside the number");
            }
            return negative ? number.negate() : number;
        } catch (NumberFormatException e) {
            throw new RowException("\"" + value + "\" is not an amount");
        }
    }

    static DateTimeFormatter dateFormatter(String pattern) {
        try {
            // STRICT rejects 31/02; it needs "u" (proleptic year) instead of "y" (year of era).
            return DateTimeFormatter.ofPattern(yearOfEraToYear(pattern), Locale.ROOT)
                    .withResolverStyle(ResolverStyle.STRICT);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(
                    ErrorCode.MAPPING_INVALID_DATE_PATTERN,
                    "\"" + pattern + "\" is not a valid date format: " + e.getMessage());
        }
    }

    /** Replaces the pattern letter "y" with "u", leaving quoted literals ('...') alone. */
    static String yearOfEraToYear(String pattern) {
        StringBuilder result = new StringBuilder(pattern.length());
        boolean quoted = false;
        for (char c : pattern.toCharArray()) {
            if (c == '\'') {
                quoted = !quoted;
            }
            result.append(!quoted && c == 'y' ? 'u' : c);
        }
        return result.toString();
    }

    private static List<CSVRecord> read(String csv, char delimiter) {
        String text = csv.startsWith(BOM) ? csv.substring(1) : csv;
        CSVFormat format = CSVFormat.DEFAULT
                .builder()
                .setDelimiter(delimiter)
                .setIgnoreEmptyLines(true)
                .get();
        try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
            List<CSVRecord> records = parser.getRecords();
            if (records.isEmpty()) {
                throw new BadRequestException(ErrorCode.CSV_EMPTY, "The file is empty");
            }
            return records;
        } catch (IOException | UncheckedIOException e) {
            throw new BadRequestException(ErrorCode.CSV_INVALID, "The file is not a valid CSV: " + e.getMessage());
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
                    ErrorCode.MAPPING_COLUMN_MISSING,
                    "The file has no column " + String.join(", ", missing) + ": check the mapping or the header row",
                    Map.of("columns", List.copyOf(missing)));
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
        if (trimmed.startsWith(BOM)) {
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
