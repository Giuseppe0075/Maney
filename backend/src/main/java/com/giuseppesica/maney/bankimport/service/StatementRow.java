package com.giuseppesica.maney.bankimport.service;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One movement of a bank statement, whatever its format (docs/statement-adapters.md).
 *
 * @param row the file's record number, for messages (the header is 1 when it is the first line)
 * @param amount signed, as it moved the account (net of fees and tax withheld)
 * @param currency null means the account's
 * @param counterparty the other party's name when known
 * @param counterpartyIban the other party's IBAN when known (upper case, no spaces)
 * @param balance the account's balance after the row, when the file says it
 * @param merchantCategory the merchant's type in words, e.g. "Grocery stores, supermarkets" (from the MCC), or null
 * @param kindHint TRANSFER for a top-up or a move between own accounts; null leaves the kind to the usual suggestion
 */
public record StatementRow(
        long row,
        LocalDate date,
        BigDecimal amount,
        String currency,
        String description,
        String counterparty,
        String counterpartyIban,
        String externalId,
        BigDecimal balance,
        String merchantCategory,
        KindHint kindHint) {

    public enum KindHint {
        TRANSFER
    }

    /** A row with only the columns a saved mapping can read. */
    static StatementRow basic(
            long row,
            LocalDate date,
            BigDecimal amount,
            String currency,
            String description,
            String counterparty,
            String externalId,
            BigDecimal balance) {
        return new StatementRow(
                row, date, amount, currency, description, counterparty, null, externalId, balance, null, null);
    }
}
