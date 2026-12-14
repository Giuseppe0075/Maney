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
 * Reads the CSV that Google Sheets downloads for the "Log Entrate/Uscite" tab (File > Download > CSV). Columns are
 * found by their header, so extra columns (the per-category subcategory columns, the pivot table) are ignored. Values
 * use Italian formats: dates dd/MM/yyyy, amounts like {@code 1.004,34}.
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

    private static final List<String> REQUIRED = List.of(DATE, AMOUNT, FROM, TO);
    private static final int HEADER_SEARCH_ROWS = 10;
    private static final DateTimeFormatter IT_DATE =
            DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern THOUSANDS_ONLY = Pattern.compile("\\d{1,3}(\\.\\d{3})+");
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
        List<CSVRecord> records = read(csv);
        int headerIndex = findHeader(records);
        Map<String, Integer> columns = columns(records.get(headerIndex));

        List<SheetRow> rows = new ArrayList<>();
        List<RowIssue> errors = new ArrayList<>();
        List<RowIssue> warnings = new ArrayList<>();
        Map<String, Integer> categories = new LinkedHashMap<>();
        int skipped = 0;
        for (CSVRecord record : records.subList(headerIndex + 1, records.size())) {
            Cells cells = new Cells(record, columns);
            long row = record.getRecordNumber();
            if (cells.isBlank(DATE, AMOUNT, FROM, TO, CATEGORY)) {
                continue;
            }
            String category = cells.get(CATEGORY);
            String subcategory = subcategory(cells, category);
            if (!category.isEmpty()) {
                categories.merge(category, 1, Integer::sum);
                if (!subcategory.isEmpty()) {
                    categories.merge(category + SUBCATEGORY_SEPARATOR + subcategory, 1, Integer::sum);
                }
                if (skipKeys.contains(categoryKey(category))
                        || skipKeys.contains(categoryKey(category + SUBCATEGORY_SEPARATOR + subcategory))) {
                    skipped++;
                    continue;
                }
            }
            try {
                rows.add(toRow(row, cells, category, subcategory, warnings));
            } catch (RowException e) {
                errors.add(new RowIssue(row, e.getMessage()));
            }
        }
        return new Result(rows, errors, warnings, categories, skipped);
    }

    /** The subcategory cell, or the column named after the category where the sheet also keeps it. */
    private static String subcategory(Cells cells, String category) {
        String subcategory = cells.get(SUBCATEGORY);
        if (subcategory.isEmpty() && !category.isEmpty()) {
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
            throw new RowException("Neither \"Da\" nor \"A\" is set: which account does it belong to?");
        }
        if (from.equalsIgnoreCase(to)) {
            throw new RowException("\"Da\" and \"A\" are the same account (" + from + ")");
        }
        if (category.isEmpty()) {
            warnings.add(new RowIssue(row, "No category"));
        }
        return new SheetRow(
                row,
                cells.get(TIMESTAMP),
                date,
                amount,
                emptyToNull(from),
                emptyToNull(to),
                emptyToNull(category),
                emptyToNull(subcategory),
                emptyToNull(cells.get(NOTE)),
                parseTracked(row, cells.getColumnStartingWith(TRACKING_PREFIX), warnings),
                Arrays.stream(cells.get(TAG).split("[,;]"))
                        .map(String::trim)
                        .filter(t -> !t.isEmpty())
                        .toList());
    }

    static LocalDate parseDate(String value) {
        if (value.isEmpty()) {
            throw new RowException("The date (\"Data\") is empty");
        }
        try {
            return value.contains("-") ? LocalDate.parse(value) : LocalDate.parse(value, IT_DATE);
        } catch (DateTimeParseException e) {
            throw new RowException("\"" + value + "\" is not a date like 30/11/2026");
        }
    }

    /** Accepts {@code 55,65}, {@code 1.004,34}, {@code € 1.004,34}, {@code 1004.34}; returns the absolute value. */
    static BigDecimal parseAmount(String value) {
        String s = value.replace("€", "")
                .replace(" ", "")
                .replace(" ", "")
                .replace("\\", "")
                .trim();
        if (s.isEmpty()) {
            throw new RowException("The amount (\"Importo\") is empty");
        }
        if (s.contains(",")) {
            s = s.replace(".", "").replace(',', '.');
        } else if (THOUSANDS_ONLY.matcher(s.replace("-", "")).matches()) {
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
        warnings.add(new RowIssue(row, "Unknown \"Tracciamento\" value \"" + value + "\": using the default"));
        return null;
    }

    private static List<CSVRecord> read(String csv) {
        String text = csv.startsWith("﻿") ? csv.substring(1) : csv;
        String firstLine = text.lines().findFirst().orElse("");
        char delimiter = firstLine.chars().filter(c -> c == ';').count()
                        > firstLine.chars().filter(c -> c == ',').count()
                ? ';'
                : ',';
        CSVFormat format = CSVFormat.DEFAULT.builder().setDelimiter(delimiter).get();
        try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
            List<CSVRecord> records = parser.getRecords();
            if (records.isEmpty()) {
                throw new BadRequestException("The file is empty");
            }
            return records;
        } catch (IOException | java.io.UncheckedIOException e) {
            throw new BadRequestException("The file is not a valid CSV: " + e.getMessage());
        }
    }

    private static int findHeader(List<CSVRecord> records) {
        for (int i = 0; i < Math.min(HEADER_SEARCH_ROWS, records.size()); i++) {
            if (columns(records.get(i)).keySet().containsAll(REQUIRED)) {
                return i;
            }
        }
        throw new BadRequestException("This is not the \"Log Entrate/Uscite\" tab: the columns "
                + "Data, Importo, Da and A were not found in the first rows");
    }

    /** Lower-case header name to column index; the first column with a name wins. */
    private static Map<String, Integer> columns(CSVRecord header) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i).trim().toLowerCase(Locale.ROOT);
            if (!name.isEmpty()) {
                columns.putIfAbsent(name, i);
            }
        }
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

        String getColumnStartingWith(String prefix) {
            return columns.keySet().stream()
                    .filter(name -> name.startsWith(prefix))
                    .findFirst()
                    .map(this::getColumn)
                    .orElse("");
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
