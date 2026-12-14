package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.AccountType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/** The statements under {@code src/test/resources/statements/}: invented data in the real files' structure. */
final class Fixtures {

    private Fixtures() {}

    /** The file's text as an upload reads it (decoded, BOM stripped, repaired). */
    static String statement(String name) {
        byte[] bytes = bytes(name);
        return StatementText.read(new ByteArrayInputStream(bytes), bytes.length);
    }

    static byte[] bytes(String name) {
        try (InputStream in = Fixtures.class.getResourceAsStream("/statements/" + name)) {
            if (in == null) {
                throw new IllegalArgumentException("No fixture " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Account account(String currency) {
        return new Account(1L, "Test", AccountType.CHECKING, currency);
    }
}
