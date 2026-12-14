package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.RowError;
import com.giuseppesica.maney.bankimport.service.BankCsvParser.Cells;
import com.giuseppesica.maney.bankimport.service.BankCsvParser.RowException;
import com.giuseppesica.maney.common.Iban;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.ledger.model.Account;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVRecord;

/**
 * Trade Republic's transaction export: one list of card payments, transfers, direct debits, interest, saveback rewards
 * and trades. Only {@code CASH} rows are imported; trades ({@code TRADING}) belong to Investments and are left out with a
 * warning. Amount = amount + fee + tax (fee and tax are negative when charged).
 */
final class TradeRepublicCsvAdapter implements StatementAdapter {

    private static final ZoneId ROME = ZoneId.of("Europe/Rome");

    private static final List<String> HEADER = List.of(
            "datetime",
            "date",
            "account_type",
            "category",
            "type",
            "amount",
            "currency",
            "description",
            "transaction_id",
            "counterparty_name",
            "counterparty_iban");

    /** "Outgoing transfer for NAME (IBAN)", "Incoming transfer from NAME (IBAN)", "... transfer to NAME (IBAN)". */
    private static final Pattern TRANSFER_PARTY =
            Pattern.compile("(?i)\\b(?:to|from|for)\\s+(.+?)\\s*\\(([^)]*)\\)\\s*$");

    private static final int MAX_TRADE_NAME = 40;

    @Override
    public BankPreset format() {
        return BankPreset.TRADE_REPUBLIC;
    }

    @Override
    public boolean recognizes(String text) {
        CSVRecord header = BankCsvParser.firstRecord(text);
        if (header == null || !"datetime".equals(BankCsvParser.key(header.get(0)))) {
            return false;
        }
        Map<String, Integer> columns = BankCsvParser.columns(header);
        return HEADER.stream().allMatch(columns::containsKey);
    }

    @Override
    public Statement read(String text, Account account) {
        List<CSVRecord> records = BankCsvParser.records(text, ',');
        if (records.size() - 1 > BankCsvParser.MAX_ROWS) {
            throw new BadRequestException(
                    ErrorCode.CSV_TOO_MANY_ROWS,
                    "The file has too many rows (at most " + BankCsvParser.MAX_ROWS + ")",
                    Map.of("maxRows", BankCsvParser.MAX_ROWS));
        }
        Map<String, Integer> columns = BankCsvParser.columns(records.getFirst());
        List<StatementRow> rows = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        int read = 0;
        int skipped = 0;
        for (CSVRecord record : records.subList(1, records.size())) {
            Cells cells = new Cells(record, columns);
            if (cells.isBlank()) {
                continue;
            }
            read++;
            long row = record.getRecordNumber();
            String category = cells.get("category").toUpperCase(Locale.ROOT);
            if (!"CASH".equals(category)) {
                skipped++;
                errors.add(new RowError(row, skipReason(category, cells), true));
                continue;
            }
            try {
                rows.add(toRow(row, cells));
            } catch (RowException e) {
                errors.add(new RowError(row, e.getMessage()));
            }
        }
        return new Statement(rows, errors, read, skipped);
    }

    private static String skipReason(String category, Cells cells) {
        if ("TRADING".equals(category)) {
            String trade = (cells.get("type") + " " + cells.get("name")).trim();
            if (trade.length() > MAX_TRADE_NAME) {
                trade = trade.substring(0, MAX_TRADE_NAME).trim() + "…";
            }
            return "Trade (" + trade + "): record it in Investments";
        }
        return "Not a cash movement (" + (category.isEmpty() ? "no category" : category) + "): left out";
    }

    private static StatementRow toRow(long row, Cells cells) {
        LocalDate date = date(cells.get("datetime"), cells.get("date"));
        BigDecimal amount = number(cells.get("amount"), "amount")
                .add(number(cells.get("fee"), "fee"))
                .add(number(cells.get("tax"), "tax"));
        BankCsvParser.requireAmount(amount);
        amount = amount.setScale(Math.max(2, amount.stripTrailingZeros().scale()));
        String currency = BankCsvParser.currency(cells.get("currency"));
        String type = cells.get("type").toUpperCase(Locale.ROOT);
        String description = BankCsvParser.cut(cells.get("description"), BankCsvParser.MAX_DESCRIPTION);
        String name = cells.get("name");
        String counterparty;
        String counterpartyIban = null;
        String merchantCategory = null;
        if ("CARD_TRANSACTION".equals(type)) {
            counterparty = name;
            merchantCategory = MerchantCategories.label(cells.get("mcc_code"));
        } else if (type.startsWith("TRANSFER")) {
            // The description names the real payee; counterparty_name can be the user themselves (a direct debit).
            counterparty = cells.get("counterparty_name");
            counterpartyIban = Iban.normalize(cells.get("counterparty_iban"));
            Matcher m = description == null ? null : TRANSFER_PARTY.matcher(description);
            if (m != null && m.find()) {
                counterparty = m.group(1);
                String inBrackets = Iban.normalize(m.group(2));
                if (Iban.isValid(inBrackets)) {
                    counterpartyIban = inBrackets;
                }
            }
        } else {
            counterparty = name;
        }
        if (counterparty != null && description != null && counterparty.trim().equalsIgnoreCase(description)) {
            // Card payments repeat the merchant in both columns: once is enough for notes, rules and Jev.
            counterparty = null;
        }
        return new StatementRow(
                row,
                date,
                amount,
                currency,
                description,
                BankCsvParser.cut(counterparty, BankCsvParser.MAX_COUNTERPARTY),
                Iban.isValid(counterpartyIban) ? counterpartyIban : null,
                BankCsvParser.cut(cells.get("transaction_id"), BankCsvParser.MAX_EXTERNAL_ID),
                null,
                merchantCategory,
                null);
    }

    /**
     * The day of the payment in Italy, as the app shows it: {@code datetime} is an instant in UTC (a card payment at
     * 00:30 on the 1st in Rome is 23:30Z on the 31st). The {@code date} column is the fallback.
     */
    private static LocalDate date(String datetime, String date) {
        if (!datetime.isEmpty()) {
            try {
                return Instant.parse(datetime).atZone(ROME).toLocalDate();
            } catch (DateTimeParseException e) {
                // fall back to the date column
            }
        }
        if (date.isEmpty()) {
            throw new RowException("The date is empty");
        }
        try {
            return LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            throw new RowException("\"" + date + "\" is not a date like 2026-12-31");
        }
    }

    /** A decimal-point number; empty is zero. */
    private static BigDecimal number(String value, String column) {
        if (value.isEmpty()) {
            return BigDecimal.ZERO;
        }
        try {
            return BankCsvParser.parseDecimal(value, '.');
        } catch (RowException e) {
            throw new RowException("The " + column + " \"" + value + "\" is not a number like -12.50");
        }
    }
}
