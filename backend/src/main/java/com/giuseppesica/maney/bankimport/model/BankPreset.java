package com.giuseppesica.maney.bankimport.model;

/** Built-in ways to read a bank export. Presets are code, not rows. */
public enum BankPreset {
    /** Revolut's account statement CSV. */
    REVOLUT,
    /** Any bank: the user maps the columns in a saved mapping. */
    GENERIC
}
