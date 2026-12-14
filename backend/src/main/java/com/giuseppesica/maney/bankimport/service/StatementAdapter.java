package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.ledger.model.Account;

/** Reads one bank format into a {@link Statement} (docs/statement-adapters.md). Stateless and pure. */
public interface StatementAdapter {

    BankPreset format();

    /** True when the text is this adapter's format; looks at the header or the section titles only. */
    boolean recognizes(String text);

    /**
     * Reads the statement. Rows that cannot be read become row errors, not failures.
     *
     * @param account the account the statement is imported into; its currency picks the section of a multi-account
     *     file
     * @throws com.giuseppesica.maney.common.exception.BadRequestException if the file cannot be read as this format
     */
    Statement read(String text, Account account);
}
