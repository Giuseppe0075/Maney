package com.giuseppesica.maney.importer.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.importer.dto.RowIssue;
import com.giuseppesica.maney.importer.service.SheetCsvParser.RowException;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Reads the CSV of the sheet's "Log Transazioni" tab: trades on the left ({@code Data, Ticker, Quantità, Prezzo
 * d'acquisto, Commissioni, Valore di carico, Totale}) and, to the right, the instrument list with its own header
 * ({@code Ticker, Valuta, Asset, Prezzo - Metodo 1 (G. Finance), Prezzo - Metodo 2 (ISIN), ..., Tassazione}). A trade's
 * {@code Ticker} is the name of an instrument in that list.
 */
final class TradeSheetParser {

    record Trade(
            long row,
            LocalDate date,
            String instrument,
            boolean sell,
            BigDecimal quantity,
            BigDecimal amount,
            BigDecimal fees,
            String content) {}

    record Instrument(
            String name, String currency, AssetClass assetClass, String symbol, String isin, BigDecimal taxRate) {}

    record Result(
            List<Trade> trades, Map<String, Instrument> instruments, List<RowIssue> errors, List<RowIssue> warnings) {}

    private static final int HEADER_SEARCH_ROWS = 10;
    private static final BigDecimal DEFAULT_TAX = new BigDecimal("0.26");
    private static final Pattern ISIN = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]");
    private static final Map<String, String> YAHOO_SUFFIX =
            Map.of("AMS", ".AS", "LON", ".L", "ETR", ".DE", "BIT", ".MI", "EPA", ".PA", "SWX", ".SW", "FRA", ".F");

    private TradeSheetParser() {}

    static Result parse(String csv) {
        List<CSVRecord> records = read(csv);
        int headerIndex = findHeader(records);
        Columns c = Columns.of(records.get(headerIndex));
        List<RowIssue> errors = new ArrayList<>();
        List<RowIssue> warnings = new ArrayList<>();

        Map<String, Instrument> instruments = new LinkedHashMap<>();
        if (c.listName >= 0) {
            for (CSVRecord record : records.subList(headerIndex + 1, records.size())) {
                String name = cell(record, c.listName);
                if (name.isEmpty()) {
                    continue;
                }
                try {
                    Instrument instrument = toInstrument(record, c);
                    if (instruments.putIfAbsent(key(name), instrument) != null) {
                        warnings.add(new RowIssue(
                                record.getRecordNumber(),
                                "Instrument \"" + name + "\" is listed twice: using the first"));
                    }
                } catch (RowException e) {
                    errors.add(new RowIssue(record.getRecordNumber(), e.getMessage()));
                }
            }
        }

        List<Trade> trades = new ArrayList<>();
        for (CSVRecord record : records.subList(headerIndex + 1, records.size())) {
            long row = record.getRecordNumber();
            if (cell(record, c.date).isEmpty()
                    && cell(record, c.ticker).isEmpty()
                    && cell(record, c.quantity).isEmpty()) {
                continue;
            }
            try {
                Trade trade = toTrade(record, c, warnings);
                if (!instruments.containsKey(key(trade.instrument()))) {
                    throw new RowException("\"" + trade.instrument() + "\" is not in the instrument list on the right");
                }
                trades.add(trade);
            } catch (RowException e) {
                errors.add(new RowIssue(row, e.getMessage()));
            }
        }
        return new Result(trades, instruments, errors, warnings);
    }

    /** Instruments are matched case-insensitively and ignoring surrounding spaces. */
    static String key(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }

    private static Trade toTrade(CSVRecord record, Columns c, List<RowIssue> warnings) {
        long row = record.getRecordNumber();
        LocalDate date = SheetCsvParser.parseDate(cell(record, c.date));
        String instrument = cell(record, c.ticker);
        if (instrument.isEmpty()) {
            throw new RowException("The instrument (\"Ticker\") is empty");
        }
        BigDecimal signedQuantity = parseDecimal(cell(record, c.quantity), "Quantità");
        if (signedQuantity.signum() == 0) {
            throw new RowException("The quantity is zero");
        }
        boolean sell = signedQuantity.signum() < 0;
        BigDecimal quantity = signedQuantity.abs();
        BigDecimal fees = optionalMoney(record, c.fees).map(BigDecimal::abs).orElse(BigDecimal.ZERO);
        Optional<BigDecimal> carrying = optionalMoney(record, c.carrying).map(BigDecimal::abs);
        Optional<BigDecimal> total = optionalMoney(record, c.total).map(BigDecimal::abs);
        Optional<BigDecimal> price = optionalPrice(record, c.price);

        BigDecimal amount;
        if (sell) {
            amount = carrying.or(() -> price.map(p -> p.multiply(quantity).setScale(2, RoundingMode.HALF_EVEN)))
                    .orElseThrow(() -> new RowException("The sell has no \"Valore di carico\" nor price"));
            warnings.add(new RowIssue(
                    row, "Sell imported with amount " + amount + " and fees " + fees + ", no taxes: check it"));
        } else if (total.isPresent()) {
            amount = total.get().subtract(fees);
            if (carrying.isPresent()
                    && carrying.get().compareTo(amount) != 0
                    && carrying.get().compareTo(total.get()) != 0) {
                warnings.add(new RowIssue(
                        row,
                        "\"Valore di carico\" " + carrying.get() + " does not match \"Totale\" " + total.get()
                                + " minus fees " + fees + ": using the total"));
            }
        } else {
            amount = carrying.or(() -> price.map(p -> p.multiply(quantity).setScale(2, RoundingMode.HALF_EVEN)))
                    .orElseThrow(() -> new RowException("The trade has no \"Totale\", \"Valore di carico\" nor price"));
        }
        if (amount.signum() <= 0) {
            throw new RowException("The amount without fees is not positive");
        }
        String content = String.join(
                "|",
                date.toString(),
                key(instrument),
                signedQuantity.stripTrailingZeros().toPlainString(),
                amount.toPlainString(),
                fees.toPlainString());
        return new Trade(row, date, instrument, sell, quantity, amount, fees, content);
    }

    private static Instrument toInstrument(CSVRecord record, Columns c) {
        String name = cell(record, c.listName);
        String isin = cell(record, c.isin).toUpperCase(Locale.ROOT).replace(" ", "");
        if (!ISIN.matcher(isin).matches()) {
            throw new RowException("Instrument \"" + name + "\" has no valid ISIN (\"" + isin + "\")");
        }
        String currency = cell(record, c.currency).toUpperCase(Locale.ROOT);
        if (currency.equals("GBX") || currency.equals("GBP")) {
            currency = "GBP";
        }
        if (!currency.matches("[A-Z]{3}")) {
            throw new RowException("Instrument \"" + name + "\" has no valid currency (\"Valuta\")");
        }
        // Optional: prices come by ISIN (Deutsche Börse); the ticker only matters for the Yahoo provider.
        String symbol = yahooSymbol(cell(record, c.googleSymbol));
        BigDecimal taxRate = DEFAULT_TAX;
        String tax = cell(record, c.tax).replace("%", "").trim();
        if (!tax.isEmpty()) {
            taxRate = parseDecimal(tax, "Tassazione").movePointLeft(2).stripTrailingZeros();
            if (taxRate.signum() < 0 || taxRate.compareTo(BigDecimal.ONE) > 0) {
                throw new RowException("Instrument \"" + name + "\" has an invalid tax rate");
            }
        }
        return new Instrument(name, currency, assetClass(cell(record, c.asset)), symbol, isin, taxRate);
    }

    /** Google Finance {@code AMS:IWDA} → Yahoo {@code IWDA.AS}; null when unknown or empty. */
    static String yahooSymbol(String google) {
        String[] parts = google.trim().toUpperCase(Locale.ROOT).split(":");
        if (parts.length != 2 || parts[1].isBlank()) {
            return null;
        }
        String suffix = YAHOO_SUFFIX.get(parts[0].trim());
        return suffix == null ? null : parts[1].trim() + suffix;
    }

    static AssetClass assetClass(String value) {
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "stock", "azioni", "azionario", "equity" -> AssetClass.EQUITY;
            case "materie prime", "commodity", "commodities", "oro" -> AssetClass.COMMODITY;
            case "obbligazioni", "obbligazionario", "bond", "bonds" -> AssetClass.BOND;
            case "monetario", "money market", "liquidità" -> AssetClass.MONEY_MARKET;
            default -> AssetClass.OTHER;
        };
    }

    /** Italian or plain decimal with any number of decimals: {@code 45,363817}, {@code -1.234,5}, {@code 2.5}. */
    static BigDecimal parseDecimal(String value, String column) {
        String s = value.replace("€", "")
                .replace("£", "")
                .replace("$", "")
                .replace(" ", "")
                .replace(" ", "")
                .replace("\\", "")
                .trim();
        if (s.isEmpty()) {
            throw new RowException("\"" + column + "\" is empty");
        }
        s = normalizeSeparators(s, value, column);
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            throw new RowException("\"" + value + "\" in \"" + column + "\" is not a number");
        }
    }

    /**
     * Turns a number written with Italian or English separators into a plain one: when both {@code .} and {@code ,}
     * appear, the last one is the decimal separator and the other groups thousands ({@code 1.234,56} and
     * {@code 1,234.56}); a lone {@code ,} or {@code .} is the decimal separator. A decimal separator that appears more
     * than once (e.g. {@code 1.234.56}) is ambiguous: a row error rather than a guess.
     */
    private static String normalizeSeparators(String s, String value, String column) {
        int lastDot = s.lastIndexOf('.');
        int lastComma = s.lastIndexOf(',');
        if (lastDot < 0 && lastComma < 0) {
            return s;
        }
        char decimal = lastDot > lastComma ? '.' : ',';
        char thousands = decimal == '.' ? ',' : '.';
        if (s.indexOf(decimal) != s.lastIndexOf(decimal)) {
            throw new RowException("\"" + value + "\" in \"" + column + "\" is not a number: \"" + decimal
                    + "\" appears more than once");
        }
        return s.replace(String.valueOf(thousands), "").replace(decimal, '.');
    }

    private static Optional<BigDecimal> optionalMoney(CSVRecord record, int column) {
        String value = cell(record, column);
        if (value.isEmpty() || value.equals("-")) {
            return Optional.empty();
        }
        BigDecimal amount = parseDecimal(value, "amount");
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new RowException("\"" + value + "\" has more than two decimals");
        }
        return Optional.of(amount);
    }

    private static Optional<BigDecimal> optionalPrice(CSVRecord record, int column) {
        String value = cell(record, column);
        return value.isEmpty() || value.equals("-")
                ? Optional.empty()
                : Optional.of(parseDecimal(value, "Prezzo d'acquisto").abs());
    }

    static String cell(CSVRecord record, int index) {
        return index < 0 || index >= record.size() ? "" : record.get(index).trim();
    }

    /** Reads the CSV, guessing the separator (comma or semicolon) from the first rows; 400 if empty or malformed. */
    static List<CSVRecord> read(String csv) {
        String text = csv.startsWith("﻿") ? csv.substring(1) : csv;
        String sample = text.lines().limit(HEADER_SEARCH_ROWS).reduce("", String::concat);
        char delimiter = sample.chars().filter(ch -> ch == ';').count()
                        > sample.chars().filter(ch -> ch == ',').count() / 2
                ? ';'
                : ',';
        try (CSVParser parser = CSVParser.parse(
                new StringReader(text),
                CSVFormat.DEFAULT.builder().setDelimiter(delimiter).get())) {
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
            Columns c = Columns.of(records.get(i));
            if (c.date >= 0 && c.ticker >= 0 && c.quantity >= 0) {
                return i;
            }
        }
        throw new BadRequestException("This is not the \"Log Transazioni\" tab: the columns Data, Ticker and Quantità"
                + " were not found in the first rows");
    }

    /** Column indexes; -1 when absent. The instrument list starts at the second "Ticker" column. */
    private record Columns(
            int date,
            int ticker,
            int quantity,
            int price,
            int fees,
            int carrying,
            int total,
            int listName,
            int currency,
            int asset,
            int googleSymbol,
            int isin,
            int tax) {

        static Columns of(CSVRecord header) {
            List<String> names = new ArrayList<>();
            header.forEach(h -> names.add(h.trim().toLowerCase(Locale.ROOT)));
            int ticker = names.indexOf("ticker");
            int listName = ticker < 0 ? -1 : indexFrom(names, ticker + 1, n -> n.equals("ticker"));
            int tradeEnd = listName < 0 ? names.size() : listName;
            int listStart = listName < 0 ? names.size() : listName;
            return new Columns(
                    indexIn(names, 0, tradeEnd, n -> n.equals("data")),
                    ticker,
                    indexIn(names, 0, tradeEnd, n -> n.equals("quantità") || n.equals("quantita")),
                    indexIn(names, 0, tradeEnd, n -> n.startsWith("prezzo")),
                    indexIn(names, 0, tradeEnd, n -> n.startsWith("commission")),
                    indexIn(names, 0, tradeEnd, n -> n.startsWith("valore di carico")),
                    indexIn(names, 0, tradeEnd, n -> n.equals("totale")),
                    listName,
                    indexFrom(names, listStart, n -> n.equals("valuta")),
                    indexFrom(names, listStart, n -> n.equals("asset")),
                    indexFrom(names, listStart, n -> n.startsWith("prezzo - metodo 1")),
                    indexFrom(names, listStart, n -> n.contains("isin")),
                    indexFrom(names, listStart, n -> n.startsWith("tassazione")));
        }

        private static int indexFrom(List<String> names, int from, java.util.function.Predicate<String> match) {
            return indexIn(names, from, names.size(), match);
        }

        private static int indexIn(List<String> names, int from, int to, java.util.function.Predicate<String> match) {
            for (int i = from; i < to; i++) {
                if (match.test(names.get(i))) {
                    return i;
                }
            }
            return -1;
        }
    }
}
