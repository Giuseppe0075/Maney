package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.MappingSettings;
import com.giuseppesica.maney.bankimport.model.RowError;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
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
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Reads a bank CSV with a {@link MappingSettings} (a saved mapping, or the Revolut CSV preset), and the CSV and amount
 * helpers the other formats share. Rows that cannot be read become row errors, not failures.
 */
public final class BankCsvParser {

    public static final int MAX_ROWS = 20_000;
    static final int MAX_DESCRIPTION = 500;
    static final int MAX_COUNTERPARTY = 255;
    static final int MAX_EXTERNAL_ID = 100;

    private static final Pattern CURRENCY_CODE = Pattern.compile("[A-Z]{3}");
    private static final Pattern NOISE = Pattern.compile("[\\s\\u00A0\\u202F'€$£]|EUR|USD|GBP|CHF");
    private static final Pattern DOT_GROUPS = Pattern.compile("\\d{1,3}(\\.\\d{3})+");
    private static final Pattern COMMA_GROUPS = Pattern.compile("\\d{1,3}(,\\d{3})+");
    private static final int MAX_DECIMALS = 2;
    private static final ZonedDateTime SAMPLE_DATE =
            ZonedDateTime.of(2026, 12, 28, 23, 59, 58, 0, ZoneId.of("Europe/Rome"));

    /** Decides a row's kind hint from its cells (by header name); used by formats with extra columns. */
    @FunctionalInterface
    interface KindHinter {
        StatementRow.KindHint hint(Function<String, String> cells);
    }

    static final class RowException extends RuntimeException {
        RowException(String message) {
            super(message);
        }
    }

    private BankCsvParser() {}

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

    /**
     * Reads the file with the settings. {@code rowsRead} counts the non-blank data rows, {@code rowsSkipped} those left
     * out for their state; every other row is either in {@code rows} or in {@code errors}.
     */
    public static Statement parse(String csv, MappingSettings s) {
        return parse(csv, s, cells -> null);
    }

    static Statement parse(String csv, MappingSettings s, KindHinter hinter) {
        validate(s);
        List<CSVRecord> records = records(csv, s.delimiter().charAt(0));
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

        List<StatementRow> rows = new ArrayList<>();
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
                rows.add(toRow(record.getRecordNumber(), cells, s, dates, decimal, hinter.hint(cells::get)));
            } catch (RowException e) {
                errors.add(new RowError(record.getRecordNumber(), e.getMessage()));
            }
        }
        return new Statement(rows, errors, read, skipped);
    }

    private static StatementRow toRow(
            long row,
            Cells cells,
            MappingSettings s,
            DateTimeFormatter dates,
            char decimal,
            StatementRow.KindHint kindHint) {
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
        requireAmount(amount);
        String currency = present(s.currencyColumn()) ? currency(cells.get(s.currencyColumn())) : null;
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
        return new StatementRow(
                row,
                date,
                amount,
                currency,
                optional(cells, s.descriptionColumn(), MAX_DESCRIPTION),
                optional(cells, s.counterpartyColumn(), MAX_COUNTERPARTY),
                null,
                optional(cells, s.externalIdColumn(), MAX_EXTERNAL_ID),
                balance,
                null,
                kindHint);
    }

    /**
     * A movement's amount: not zero, at most two decimals.
     *
     * @throws RowException otherwise
     */
    static void requireAmount(BigDecimal amount) {
        if (amount.signum() == 0) {
            throw new RowException("The amount is zero");
        }
        if (amount.stripTrailingZeros().scale() > MAX_DECIMALS) {
            throw new RowException("The amount " + amount.toPlainString() + " has more than two decimals");
        }
    }

    /** An ISO 4217 code (upper-cased), or null when empty. */
    static String currency(String value) {
        String currency = value.trim().toUpperCase(Locale.ROOT);
        if (currency.isEmpty()) {
            return null;
        }
        if (!CURRENCY_CODE.matcher(currency).matches()) {
            throw new RowException("\"" + currency + "\" is not a currency code like EUR");
        }
        return currency;
    }

    /** The text cut to {@code max} characters; null when blank. */
    static String cut(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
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

    /**
     * Every record of the text (BOM stripped, empty lines ignored).
     *
     * @throws BadRequestException {@code CSV_EMPTY} without records, {@code CSV_INVALID} if it is not a valid CSV
     */
    static List<CSVRecord> records(String csv, char delimiter) {
        String text = StatementText.stripBom(csv);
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

    /**
     * The first record of the text, or null when the text has none or does not start as a valid CSV. Only the first
     * record is parsed, so it is cheap on a large file.
     */
    static CSVRecord firstRecord(String csv) {
        CSVFormat format = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(true).get();
        try (CSVParser parser = CSVParser.parse(new StringReader(StatementText.stripBom(csv)), format)) {
            var iterator = parser.iterator();
            return iterator.hasNext() ? iterator.next() : null;
        } catch (IOException | UncheckedIOException | IllegalStateException e) {
            return null;
        }
    }

    /** Lower-case header name to column index; the first column with a name wins. */
    static Map<String, Integer> columns(CSVRecord header) {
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

    static String key(String name) {
        String trimmed = name.trim();
        if (trimmed.startsWith(StatementText.BOM)) {
            trimmed = trimmed.substring(1).trim();
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    /** A data record read by header name (case-insensitive); a missing column reads as empty. */
    record Cells(CSVRecord record, Map<String, Integer> columns) {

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
