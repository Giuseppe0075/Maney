package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.MappingSettings;
import com.giuseppesica.maney.ledger.model.Account;

/** Any bank, read with a column mapping the user saved. Never detected automatically: the user picks the mapping. */
final class GenericCsvAdapter implements StatementAdapter {

    private final MappingSettings settings;

    GenericCsvAdapter(MappingSettings settings) {
        this.settings = settings;
    }

    @Override
    public BankPreset format() {
        return BankPreset.GENERIC;
    }

    @Override
    public boolean recognizes(String text) {
        return false;
    }

    @Override
    public Statement read(String text, Account account) {
        return BankCsvParser.parse(text, settings);
    }
}
