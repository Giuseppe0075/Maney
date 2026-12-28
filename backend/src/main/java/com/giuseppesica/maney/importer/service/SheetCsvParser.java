package com.giuseppesica.maney.importer.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.RowIssue;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Reads a CSV of historical movements (docs/historical-csv-import.md). Columns are found by their header, in Italian or
 * English and in any order, so extra columns are ignored: the "Log Entrate/Uscite" tab the app started from is one such
 * file, with its per-category subcategory columns and its pivot table. Dates are {@code 30/11/2026} or
 * {@code 2026-11-30}, amounts {@code 1.004,34} or {@code 1,004.34}.
 */
final class SheetCsvParser {

    /**
     * {@code categories}: every category label in the file ("📈 Investimenti" and "📈 Investimenti › PAC") with its
     * number of rows, in order of appearance. {@code skipped}: rows left out because their category was asked to be.
     */
    record Result(
            List<SheetRow> rows,
            List<RowIssue> errors,
            List<RowIssue> warnings,
            Map<String, Integer> categories,
            int skipped) {}

    /** Separates a category from its subcategory in a label. */
    static final String SUBCATEGORY_SEPARATOR = " › ";

    // The main name of each column; ALIASES lists the other headers it answers to.
    static final String DATE = "data";
    static final String AMOUNT = "importo";
    static final String FROM = "da";
    static final String TO = "a";
    static final String CATEGORY = "categoria";
    static final String SUBCATEGORY = "sottocategoria";
    static final String NOTE = "note";
    static final String TAG = "tag";
    static final String TIMESTAMP = "informazioni cronologiche";
    static final String TRACKING_PREFIX = "tracciamento";

    /** Other headers per column. The main name wins when a file has both. */
    private static final Map<String, List<String>> ALIASES = Map.of(
            DATE, List.of("date"),
            AMOUNT, List.of("amount"),
            FROM, List.of("from"),
            TO, List.of("to"),
            CATEGORY, List.of("category"),
            SUBCATEGORY, List.of("subcategory"),
            NOTE, List.of("notes", "nota", "descrizione", "description"),
            TAG, List.of("tags"));

    /** Headers of the "counts as income or expense" column, besides the sheet's "Tracciamento in Entrate/Uscite". */
    private static final List<String> COUNTED = List.of("conteggia", "counted");

    /** Written in "Da" or "A" in place of an account: the row is the other account's opening balance. */
    private static final Set<String> OPENING = Set.of("saldo iniziale", "opening balance");

    private static final List<String> REQUIRED = List.of(DATE, AMOUNT, FROM, TO);
    private static final int HEADER_SEARCH_ROWS = 10;
    private static final DateTimeFormatter IT_DATE =
            DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern THOUSANDS_ONLY = Pattern.compile("[1-9]\\d{0,2}(\\.\\d{3})+");
    /** {@code 1,004.34} and {@code 1,234,567}: commas that can only separate thousands. */
    private static final Pattern ENGLISH_THOUSANDS =
            Pattern.compile("[1-9]\\d{0,2}((,\\d{3})+\\.\\d{1,2}|(,\\d{3}){2,})");
    /** {@code 1,500}: 1500 in an English file, one and a half in an Italian one. */
    private static final Pattern AMBIGUOUS = Pattern.compile("[1-9]\\d{0,2},\\d{3}");

    private static final int MAX_NAME = 100;
    private static final int MAX_NOTE = 255;
    private static final int MAX_TAG = 50;
    private static final int MAX_EMOJI = 16;
    private static final Set<String> YES = Set.of("si", "sì", "yes", "true", "vero", "y", "s", "x", "1");
    private static final Set<String> NO = Set.of("no", "false", "falso", "n", "0");

    private SheetCsvParser() {}

    static Result parse(String csv) {
        return parse(csv, Set.of());
    }

    /**
     * {@code skip}: category labels whose rows are left out (before they are checked), matched as
     * {@link #categoryKey} does: case and leading emoji ignored, "Category" covers its subcategories.
     */
    static Result parse(String csv, Set<String> skip) {
        Set<String> skipKeys = new HashSet<>();
        skip.forEach(label -> skipKeys.add(categoryKey(label)));
        Table table = read(csv);
        List<CSVRecord> records = table.records();
        int headerIndex = table.header();
        Map<String, Integer> columns = columns(records.get(headerIndex));

        List<SheetRow> rows = new ArrayList<>();
        List<RowIssue> errors = new ArrayList<>();
        List<RowIssue> warnings = new ArrayList<>();
        Map<String, Integer> categories = new LinkedHashMap<>();
        // One label per category, as it is first written: "Cura Personale" and "Cura personale" are the same.
        Map<String, String> labels = new HashMap<>();
        int skipped = 0;
        Long firstNegative = null;
        int negatives = 0;
        Long firstUncategorized = null;
        int uncategorized = 0;
        for (CSVRecord record : records.subList(headerIndex + 1, records.size())) {
            Cells cells = new Cells(record, columns);
            long row = record.getRecordNumber();
            if (cells.isBlank(DATE, AMOUNT, FROM, TO, CATEGORY)) {
                continue;
            }
            String category = cells.get(CATEGORY);
            String subcategory = subcategory(cells, category);
            if (!category.isEmpty()) {
                categories.merge(labels.computeIfAbsent(categoryKey(category), k -> category), 1, Integer::sum);
                if (!subcategory.isEmpty()) {
                    String full = category + SUBCATEGORY_SEPARATOR + subcategory;
                    categories.merge(labels.computeIfAbsent(categoryKey(full), k -> full), 1, Integer::sum);
                }
                if (skipKeys.contains(categoryKey(category))
                        || skipKeys.contains(categoryKey(category + SUBCATEGORY_SEPARATOR + subcategory))) {
                    skipped++;
                    continue;
                }
            }
            try {
                SheetRow parsed = toRow(row, cells, category, subcategory, warnings);
                rows.add(parsed);
                if (category.isEmpty() && !parsed.opening() && (parsed.from() == null || parsed.to() == null)) {
                    firstUncategorized = firstUncategorized == null ? row : firstUncategorized;
                    uncategorized++;
                }
                if (cells.get(AMOUNT).contains("-")) {
                    firstNegative = firstNegative == null ? row : firstNegative;
                    negatives++;
                }
            } catch (RowException e) {
                errors.add(new RowIssue(row, e.getMessage()));
            }
        }
        if (firstNegative != null) {
            // Once per file: some files write every expense as a negative amount.
            warnings.add(new RowIssue(
                    firstNegative,
                    "The minus sign is ignored (" + negatives + " rows in the file): only \"Da\" (from) and "
                            + "\"A\" (to) say which way the money goes"));
        }
        if (firstUncategorized != null) {
            // Once per file too: some files have no category for any income.
            warnings.add(new RowIssue(
                    firstUncategorized, "No category" + (uncategorized == 1 ? "" : " (" + uncategorized + " rows)")));
        }
        return new Result(rows, errors, warnings, categories, skipped);
    }

    /**
     * The subcategory cell or, in the "Log Entrate/Uscite" tab only, the column named after the category where that
     * sheet also keeps it. Other files may have such a column for something else (an amount per category, say).
     */
    private static String subcategory(Cells cells, String category) {
        String subcategory = cells.get(SUBCATEGORY);
        if (subcategory.isEmpty() && !category.isEmpty() && cells.isOriginalSheet()) {
            subcategory = cells.getColumn(category.toLowerCase(Locale.ROOT));
        }
        return subcategory;
    }

    /** "📈 Investimenti › PAC" → "investimenti › pac": the form category labels are compared in. */
    static String categoryKey(String label) {
        int separator = label.indexOf('›');
        String category = separator < 0 ? label : label.substring(0, separator);
        String name = CategoryLabel.parse(category).name().toLowerCase(Locale.ROOT);
        if (separator < 0) {
            return name;
        }
        String subcategory = label.substring(separator + 1).trim().toLowerCase(Locale.ROOT);
        return subcategory.isEmpty() ? name : name + SUBCATEGORY_SEPARATOR + subcategory;
    }

    private static SheetRow toRow(long row, Cells cells, String category, String subcategory, List<RowIssue> warnings) {
        LocalDate date = parseDate(cells.get(DATE));
        BigDecimal amount = parseAmount(cells.get(AMOUNT));
        String from = cells.get(FROM);
        String to = cells.get(TO);
        if (from.isEmpty() && to.isEmpty()) {
            throw new RowException("Neither \"Da\" (from) nor \"A\" (to) is set: which account does it belong to?");
        }
        if (from.equalsIgnoreCase(to)) {
            throw new RowException("\"Da\" (from) and \"A\" (to) are the same account (" + from + ")");
        }
        boolean opensTo = isOpening(from);
        boolean opensFrom = isOpening(to);
        if (opensTo && to.isEmpty() || opensFrom && from.isEmpty() || opensTo && opensFrom) {
            throw new RowException("An opening balance needs the account it belongs to in the other column");
        }
        List<String> tags = Arrays.stream(cells.get(TAG).split("[,;]"))
                .map(String::trim)
                .filter(t -> !t.isEmpty())
                .toList();
        String note = cells.get(NOTE);
        CategoryLabel label = CategoryLabel.parse(category);
        checkLength("account", from, MAX_NAME);
        checkLength("account", to, MAX_NAME);
        checkLength("category", label.name(), MAX_NAME);
        checkLength("category's emoji", label.emoji() == null ? "" : label.emoji(), MAX_EMOJI);
        checkLength("subcategory", subcategory, MAX_NAME);
        checkLength("note", note, MAX_NOTE);
        tags.forEach(tag -> checkLength("tag", tag, MAX_TAG));
        return new SheetRow(
                row,
                cells.get(TIMESTAMP),
                date,
                amount,
                opensTo ? null : emptyToNull(from),
                opensFrom ? null : emptyToNull(to),
                emptyToNull(category),
                emptyToNull(subcategory),
                emptyToNull(note),
                parseTracked(row, cells.counted(), warnings),
                tags,
                opensTo || opensFrom);
    }

    private static boolean isOpening(String account) {
        return OPENING.contains(account.toLowerCase(Locale.ROOT));
    }

    private static void checkLength(String what, String value, int max) {
        if (value.length() > max) {
            throw new RowException("The " + what + " is too long (at most " + max + " characters)");
        }
    }

    static LocalDate parseDate(String value) {
        if (value.isEmpty()) {
            throw new RowException("The date is empty");
        }
        try {
            return value.contains("-") ? LocalDate.parse(value) : LocalDate.parse(value, IT_DATE);
        } catch (DateTimeParseException e) {
            throw new RowException("\"" + value + "\" is not a date like 30/11/2026 or 2026-11-30");
        }
    }

    /** Accepts {@code 55,65}, {@code 1.004,34}, {@code € 1.004,34}, {@code 1004.34}, {@code 1,004.34}; returns the absolute value. */
    static BigDecimal parseAmount(String value) {
        String s = value.replace("€", "")
                .replace(" ", "")
                .replace(" ", "")
                .replace("\\", "")
                .trim();
        if (s.isEmpty()) {
            throw new RowException("The amount is empty");
        }
        String digits = s.replace("-", "");
        if (AMBIGUOUS.matcher(digits).matches()) {
            throw new RowException(
                    "\"" + value + "\" can be read in two ways: write thousands without the comma, or two decimals");
        }
        if (ENGLISH_THOUSANDS.matcher(digits).matches()) {
            s = s.replace(",", "");
        } else if (s.contains(",")) {
            if (s.lastIndexOf('.') > s.lastIndexOf(',')) {
                throw new RowException("\"" + value + "\" is not an amount like 1.004,34 or 1,004.34");
            }
            s = s.replace(".", "").replace(',', '.');
        } else if (THOUSANDS_ONLY.matcher(digits).matches()) {
            s = s.replace(".", "");
        }
        BigDecimal amount;
        try {
            amount = new BigDecimal(s).abs();
        } catch (NumberFormatException e) {
            throw new RowException("\"" + value + "\" is not an amount like 55,65");
        }
        if (amount.signum() == 0) {
            throw new RowException("The amount is zero");
        }
        if (amount.scale() > 2 && amount.stripTrailingZeros().scale() > 2) {
            throw new RowException("\"" + value + "\" has more than two decimals");
        }
        return amount;
    }

    private static Boolean parseTracked(long row, String value, List<RowIssue> warnings) {
        String v = value.toLowerCase(Locale.ROOT);
        if (v.isEmpty()) {
            return null;
        }
        if (YES.contains(v)) {
            return true;
        }
        if (NO.contains(v)) {
            return false;
        }
        warnings.add(new RowIssue(row, "\"" + value + "\" is not yes or no in the counted column: using the default"));
        return null;
    }

    /** The file's records and the index of the one with the column names. */
    private record Table(List<CSVRecord> records, int header) {}

    /**
     * Reads the file with the separator under which its header is found: a title line above the header says nothing
     * about the separator.
     */
    private static Table read(String csv) {
        String text = csv.startsWith("\uFEFF") ? csv.substring(1) : csv;
        BadRequestException invalid = null;
        for (char delimiter : new char[] {',', ';'}) {
            CSVFormat format =
                    CSVFormat.DEFAULT.builder().setDelimiter(delimiter).get();
            try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
                List<CSVRecord> records = parser.getRecords();
                for (int i = 0; i < Math.min(HEADER_SEARCH_ROWS, records.size()); i++) {
                    if (columns(records.get(i)).keySet().containsAll(REQUIRED)) {
                        return new Table(records, i);
                    }
                }
            } catch (IOException | java.io.UncheckedIOException e) {
                invalid = new BadRequestException("The file is not a valid CSV: " + e.getMessage());
            }
        }
        throw invalid != null
                ? invalid
                : new BadRequestException("The columns Data, Importo, Da and A (or Date, Amount, From and To) were "
                        + "not found in the first rows of the file");
    }

    /** Lower-case header name to column index, plus each main name found under an alias; the first column wins. */
    private static Map<String, Integer> columns(CSVRecord header) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i).trim().toLowerCase(Locale.ROOT);
            if (!name.isEmpty()) {
                columns.putIfAbsent(name, i);
            }
        }
        ALIASES.forEach((main, others) -> others.stream()
                .filter(columns::containsKey)
                .findFirst()
                .ifPresent(alias -> columns.putIfAbsent(main, columns.get(alias))));
        return columns;
    }

    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    private record Cells(CSVRecord record, Map<String, Integer> columns) {

        String get(String column) {
            return getColumn(column);
        }

        String getColumn(String column) {
            Integer index = columns.get(column);
            return index == null || index >= record.size()
                    ? ""
                    : record.get(index).trim();
        }

        /** The yes/no cell that says whether the movement counts as income or expense; empty without the column. */
        String counted() {
            return columns.keySet().stream()
                    .filter(name -> name.startsWith(TRACKING_PREFIX) || COUNTED.contains(name))
                    .findFirst()
                    .map(this::getColumn)
                    .orElse("");
        }

        boolean isOriginalSheet() {
            return columns.containsKey(TIMESTAMP)
                    || columns.keySet().stream().anyMatch(name -> name.startsWith(TRACKING_PREFIX));
        }

        boolean isBlank(String... names) {
            return Arrays.stream(names).allMatch(n -> getColumn(n).isEmpty());
        }
    }

    /** A row that cannot be imported; becomes a {@link RowIssue}. */
    static final class RowException extends RuntimeException {
        RowException(String message) {
            super(message);
        }
    }
}
