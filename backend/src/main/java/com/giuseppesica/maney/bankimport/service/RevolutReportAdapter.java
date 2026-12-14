package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.RowError;
import com.giuseppesica.maney.bankimport.service.BankCsvParser.RowException;
import com.giuseppesica.maney.common.Iban;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.ledger.model.Account;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVRecord;

/**
 * Revolut's report (Italian or English): summaries and transaction tables per section (current accounts, savings,
 * investments) and per account inside them ({@code Conto personale (EUR)}). Only the transactions of the current
 * account in the account's currency are read; its summary gives the IBAN and the closing balance. Amounts have a
 * decimal comma in the Italian report ({@code -79,80€}) and a decimal point in the English one ({@code €1,234.56}).
 */
final class RevolutReportAdapter implements StatementAdapter {

    private static final Pattern CURRENT_ACCOUNTS_LINE =
            Pattern.compile("(?im)^\"?(conti correnti|current accounts)\\b");
    private static final Pattern TABLE_HEADER_LINE = Pattern.compile(
            "(?im)^\"?(data\"?,\"?descrizione\"?,\"?categoria|date\"?,\"?description\"?,\"?category)\\b");

    /** A section title, e.g. "Conti correnti Riepiloghi" or "Current accounts Transaction statements". */
    private static final Pattern SECTION = Pattern.compile(
            "(?i)(.+?)\\s+(riepiloghi|summaries|estratti conto delle operazioni|transaction statements)");

    private static final Set<String> CURRENT = Set.of("conti correnti", "current accounts");

    /** An account inside a section, e.g. "Conto personale (EUR)". */
    private static final Pattern ACCOUNT = Pattern.compile("(.*?)[\\s\\u00A0]*\\(([A-Z]{3})\\)[\\s\\u00A0]*");

    private static final Pattern COUNTERPARTY =
            Pattern.compile("(?i)^(?:pagamento a favore di|pagamento da|payment to|payment from)\\s+(.+)$");
    private static final Set<String> TOP_UP = Set.of("ricarica", "top-up", "top up", "topup");
    private static final Set<String> TOTAL = Set.of("totale", "total");
    private static final Set<String> CLOSING_BALANCE = Set.of("saldo di chiusura", "closing balance");
    private static final Set<String> OPENING_BALANCE = Set.of("saldo di apertura", "opening balance");

    /** A currency sign, or a currency written in letters next to the number ({@code CHF}, {@code zł}, {@code kr.}). */
    private static final Pattern CURRENCY = Pattern.compile("\\p{Sc}|(?<!\\p{L})\\p{L}{1,4}\\.?(?!\\p{L})");

    private static final Map<String, Integer> MONTHS = months();

    @Override
    public BankPreset format() {
        return BankPreset.REVOLUT_REPORT;
    }

    @Override
    public boolean recognizes(String text) {
        return CURRENT_ACCOUNTS_LINE.matcher(text).find()
                && TABLE_HEADER_LINE.matcher(text).find();
    }

    private enum Part {
        NONE,
        CURRENT_SUMMARY,
        CURRENT_STATEMENTS,
        OTHER
    }

    /** What the report says about one current account. */
    private static final class Section {
        final String name;
        final List<List<String>> table = new ArrayList<>();
        final List<Long> tableRows = new ArrayList<>();
        Map<String, Integer> columns;
        /** The amounts' decimal separator: a comma in the Italian report, a point in the English one. */
        char decimal = ',';

        String iban;
        BigDecimal openingBalance;
        BigDecimal closingBalance;

        Section(String name) {
            this.name = name;
        }
    }

    @Override
    public Statement read(String text, Account account) {
        List<CSVRecord> records = BankCsvParser.records(text, ',');
        Map<String, Section> current = new LinkedHashMap<>();
        Set<String> ignoredAccounts = new LinkedHashSet<>();
        int otherRows = 0;

        Part part = Part.NONE;
        Section section = null;
        boolean inTable = false;
        boolean inOtherTable = false;
        for (CSVRecord record : records) {
            List<String> cells = cells(record);
            boolean blank = cells.stream().allMatch(String::isEmpty);
            String first = cells.isEmpty() ? "" : cells.getFirst();
            boolean single = !first.isEmpty() && cells.stream().skip(1).allMatch(String::isEmpty);

            if (inTable || inOtherTable) {
                if (blank || TOTAL.contains(first.toLowerCase(Locale.ROOT))) {
                    inTable = false;
                    inOtherTable = false;
                } else if (inTable) {
                    section.table.add(cells);
                    section.tableRows.add(record.getRecordNumber());
                } else {
                    otherRows++;
                }
                continue;
            }
            if (blank) {
                continue;
            }
            Matcher title = SECTION.matcher(first);
            if (single && title.matches()) {
                boolean isCurrent = CURRENT.contains(title.group(1).trim().toLowerCase(Locale.ROOT));
                boolean summary = title.group(2).toLowerCase(Locale.ROOT).startsWith("riepilog")
                        || title.group(2).toLowerCase(Locale.ROOT).startsWith("summar");
                part = !isCurrent ? Part.OTHER : summary ? Part.CURRENT_SUMMARY : Part.CURRENT_STATEMENTS;
                section = null;
                continue;
            }
            Matcher named = ACCOUNT.matcher(first);
            if (single && named.matches() && part != Part.NONE && part != Part.OTHER) {
                String currency = named.group(2);
                String name = named.group(1).trim();
                Section known = current.get(currency);
                if (known == null) {
                    known = new Section(name);
                    current.put(currency, known);
                }
                if (known.name.equalsIgnoreCase(name)) {
                    section = known;
                } else {
                    // A second account in the same currency: only the first is read.
                    ignoredAccounts.add(name + " (" + currency + ")");
                    section = null;
                }
                continue;
            }
            if (isTableHeader(cells)) {
                if (part == Part.CURRENT_STATEMENTS && section != null && isTransactionsHeader(cells)) {
                    section.columns = columns(cells);
                    section.decimal = cells.getFirst().equalsIgnoreCase("date") ? '.' : ',';
                    inTable = true;
                } else if (part == Part.OTHER) {
                    inOtherTable = true;
                }
                continue;
            }
            if (part == Part.CURRENT_SUMMARY && section != null) {
                summaryValues(cells, section);
            }
        }

        Section chosen = current.get(account.getCurrency());
        if (chosen == null) {
            List<String> currencies = List.copyOf(current.keySet());
            throw new BadRequestException(
                    ErrorCode.STATEMENT_NO_ACCOUNT_SECTION,
                    "The report has no current account in " + account.getCurrency()
                            + (currencies.isEmpty() ? "" : " (it has " + String.join(", ", currencies) + ")"),
                    Map.of("currencies", currencies));
        }
        if (chosen.table.size() > BankCsvParser.MAX_ROWS) {
            throw new BadRequestException(
                    ErrorCode.CSV_TOO_MANY_ROWS,
                    "The file has too many rows (at most " + BankCsvParser.MAX_ROWS + ")",
                    Map.of("maxRows", BankCsvParser.MAX_ROWS));
        }

        List<StatementRow> rows = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        if (otherRows > 0) {
            errors.add(new RowError(
                    0,
                    "The savings and investment sections (" + otherRows + " rows) are not imported:"
                            + " only the current account's transactions are",
                    true));
        }
        for (String ignored : ignoredAccounts) {
            errors.add(new RowError(0, "The report's other account " + ignored + " was not imported", true));
        }
        // Each row's balance, checked against the one before it, tells whether its taxes and fees are in its amount.
        BigDecimal previous = chosen.openingBalance;
        for (int i = 0; i < chosen.table.size(); i++) {
            long row = chosen.tableRows.get(i);
            List<String> cells = chosen.table.get(i);
            try {
                rows.add(toRow(row, cells, chosen.columns, chosen.decimal, previous, errors));
            } catch (RowException e) {
                errors.add(new RowError(row, e.getMessage()));
            }
            previous = balance(get(cells, chosen.columns, "saldo", "balance"), chosen.decimal);
        }
        // The closing balance is at the end of the period: the latest row's date (the report states no period end).
        LocalDate closingDate =
                rows.stream().map(StatementRow::date).max(LocalDate::compareTo).orElse(null);
        return new Statement(
                rows,
                errors,
                chosen.table.size(),
                0,
                chosen.iban,
                closingDate == null ? null : chosen.closingBalance,
                closingDate);
    }

    private static List<String> cells(CSVRecord record) {
        List<String> cells = new ArrayList<>(record.size());
        for (String value : record) {
            cells.add(clean(value));
        }
        return cells;
    }

    /** Trimmed, no-break spaces included. */
    private static String clean(String value) {
        return value.replace(' ', ' ').trim();
    }

    private static boolean isTableHeader(List<String> cells) {
        if (cells.size() < 2) {
            return false;
        }
        String a = cells.get(0).toLowerCase(Locale.ROOT);
        String b = cells.get(1).toLowerCase(Locale.ROOT);
        return (a.equals("data") && b.equals("descrizione")) || (a.equals("date") && b.equals("description"));
    }

    private static boolean isTransactionsHeader(List<String> cells) {
        if (cells.size() < 3) {
            return false;
        }
        String c = cells.get(2).toLowerCase(Locale.ROOT);
        return c.equals("categoria") || c.equals("category");
    }

    private static Map<String, Integer> columns(List<String> header) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            columns.putIfAbsent(header.get(i).toLowerCase(Locale.ROOT), i);
        }
        return columns;
    }

    /**
     * The IBAN (a label naming IBAN, the value next to it) and the opening and closing balances of an account's
     * summary.
     */
    private static void summaryValues(List<String> cells, Section section) {
        for (int i = 0; i + 1 < cells.size(); i++) {
            String label = cells.get(i).toLowerCase(Locale.ROOT);
            String value = cells.get(i + 1);
            if (section.iban == null && label.contains("iban")) {
                String iban = Iban.normalize(value);
                if (Iban.isValid(iban)) {
                    section.iban = iban;
                }
            } else if (section.closingBalance == null && CLOSING_BALANCE.contains(label)) {
                section.closingBalance = balance(value, label.equals("closing balance") ? '.' : ',');
            } else if (section.openingBalance == null && OPENING_BALANCE.contains(label)) {
                section.openingBalance = balance(value, label.equals("opening balance") ? '.' : ',');
            }
        }
    }

    /**
     * @param previous the balance before this row (the previous row's, or the summary's opening balance for the
     *     first), or null when unknown
     */
    private static StatementRow toRow(
            long row,
            List<String> cells,
            Map<String, Integer> columns,
            char decimal,
            BigDecimal previous,
            List<RowError> errors) {
        LocalDate date = date(get(cells, columns, "data", "date"));
        BigDecimal balance = balance(get(cells, columns, "saldo", "balance"), decimal);
        BigDecimal amount = withCosts(
                row,
                amount(cells, columns, decimal),
                cost(get(cells, columns, "imposte ritenute", "taxes withheld"), decimal)
                        .add(cost(get(cells, columns, "altre imposte", "other taxes"), decimal))
                        .add(cost(get(cells, columns, "costi", "fees"), decimal)),
                previous,
                balance,
                errors);
        BankCsvParser.requireAmount(amount);
        String description =
                BankCsvParser.cut(get(cells, columns, "descrizione", "description"), BankCsvParser.MAX_DESCRIPTION);
        String counterparty = null;
        if (description != null) {
            Matcher m = COUNTERPARTY.matcher(description);
            if (m.matches()) {
                counterparty = BankCsvParser.cut(m.group(1), BankCsvParser.MAX_COUNTERPARTY);
            }
        }
        String category = get(cells, columns, "categoria", "category").toLowerCase(Locale.ROOT);
        return new StatementRow(
                row,
                date,
                amount,
                null,
                description,
                counterparty,
                null,
                null,
                balance,
                null,
                TOP_UP.contains(category) ? StatementRow.KindHint.TRANSFER : null);
    }

    /**
     * The amount with the row's taxes and fees ({@code costs}, shown positive): when the balances show they are
     * already in it (previous + amount = balance), as it is; when they show they are not (previous + amount − costs =
     * balance), subtracted; when the balances are unknown or match neither, subtracted with a warning.
     */
    private static BigDecimal withCosts(
            long row,
            BigDecimal amount,
            BigDecimal costs,
            BigDecimal previous,
            BigDecimal balance,
            List<RowError> errors) {
        if (costs.signum() == 0) {
            return amount;
        }
        BigDecimal net = amount.subtract(costs);
        if (previous != null && balance != null) {
            if (previous.add(amount).compareTo(balance) == 0) {
                return amount;
            }
            if (previous.add(net).compareTo(balance) == 0) {
                return net;
            }
        }
        errors.add(new RowError(
                row,
                "Taxes and fees of " + costs.toPlainString() + " were subtracted from the amount: the report does"
                        + " not say whether they are already in it, check the reconciliation",
                true));
        return net;
    }

    /** A balance, or null when empty or unreadable (balances only check fees and feed the reconciliation hint). */
    private static BigDecimal balance(String text, char decimal) {
        if (text.isEmpty()) {
            return null;
        }
        try {
            return number(text, decimal);
        } catch (RowException e) {
            return null;
        }
    }

    /** A number with its currency (sign or letters) stripped. */
    private static BigDecimal number(String text, char decimal) {
        return BankCsvParser.parseDecimal(CURRENCY.matcher(text).replaceAll(""), decimal);
    }

    /** "Denaro in entrata/uscita" (signed), or separate money-in and money-out columns. */
    private static BigDecimal amount(List<String> cells, Map<String, Integer> columns, char decimal) {
        if (columns.containsKey("denaro in entrata/uscita") || columns.containsKey("money in/out")) {
            String text = get(cells, columns, "denaro in entrata/uscita", "money in/out");
            if (text.isEmpty()) {
                throw new RowException("The amount is empty");
            }
            return number(text, decimal);
        }
        String in = get(cells, columns, "denaro in entrata", "money in");
        String out = get(cells, columns, "denaro in uscita", "money out");
        if (in.isEmpty() && out.isEmpty()) {
            throw new RowException("The amount is empty");
        }
        BigDecimal credit = in.isEmpty() ? BigDecimal.ZERO : number(in, decimal).abs();
        BigDecimal debit =
                out.isEmpty() ? BigDecimal.ZERO : number(out, decimal).abs();
        return credit.subtract(debit);
    }

    /** A tax or fee as the report shows it (positive), or zero when empty. */
    private static BigDecimal cost(String text, char decimal) {
        return text.isEmpty() ? BigDecimal.ZERO : number(text, decimal).abs();
    }

    private static String get(List<String> cells, Map<String, Integer> columns, String italian, String english) {
        Integer index = columns.containsKey(italian) ? columns.get(italian) : columns.get(english);
        return index == null || index >= cells.size() ? "" : cells.get(index);
    }

    /** {@code 4 dic 2026} or {@code 4 Dec 2026}, month abbreviations in Italian or English, any case. */
    static LocalDate date(String value) {
        if (value.isEmpty()) {
            throw new RowException("The date is empty");
        }
        String[] parts = value.trim().split("[\\s\\u00A0]+");
        Integer month =
                parts.length == 3 ? MONTHS.get(parts[1].toLowerCase(Locale.ROOT).replace(".", "")) : null;
        if (month != null) {
            try {
                return LocalDate.of(Integer.parseInt(parts[2]), month, Integer.parseInt(parts[0]));
            } catch (NumberFormatException | DateTimeException e) {
                // Falls through to the error.
            }
        }
        throw new RowException("\"" + value + "\" is not a date like 4 dic 2026");
    }

    private static Map<String, Integer> months() {
        Map<String, Integer> months = new HashMap<>();
        String[] italian = {"gen", "feb", "mar", "apr", "mag", "giu", "lug", "ago", "set", "ott", "nov", "dic"};
        String[] english = {"jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"};
        for (int i = 0; i < 12; i++) {
            months.put(italian[i], i + 1);
            months.put(english[i], i + 1);
        }
        months.put("sept", 9);
        months.put("sett", 9);
        return Map.copyOf(months);
    }
}
