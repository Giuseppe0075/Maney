package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.ledger.model.Account;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.commons.csv.CSVRecord;

/**
 * Revolut's CSV export ({@code Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance}),
 * read with the {@link BankPresets#REVOLUT} settings: booked on the completed date, COMPLETED rows only, amount − fee.
 * A {@code TOPUP} row is a transfer (money added from a card or another bank).
 */
final class RevolutCsvAdapter implements StatementAdapter {

    private static final List<String> HEADER = List.of(
            "type",
            "product",
            "started date",
            "completed date",
            "description",
            "amount",
            "fee",
            "currency",
            "state",
            "balance");

    @Override
    public BankPreset format() {
        return BankPreset.REVOLUT;
    }

    @Override
    public boolean recognizes(String text) {
        CSVRecord header = BankCsvParser.firstRecord(text);
        if (header == null) {
            return false;
        }
        Map<String, Integer> columns = BankCsvParser.columns(header);
        return HEADER.stream().allMatch(columns::containsKey);
    }

    @Override
    public Statement read(String text, Account account) {
        return BankCsvParser.parse(
                text,
                BankPresets.REVOLUT,
                cells -> "TOPUP".equals(cells.apply("Type").toUpperCase(Locale.ROOT))
                        ? StatementRow.KindHint.TRANSFER
                        : null);
    }
}
