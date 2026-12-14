package com.giuseppesica.maney.bankimport.model;

/**
 * Built-in ways to read a bank statement (docs/statement-adapters.md). Presets are code, not rows. {@link #AUTO} is
 * only a request value (detect the format); it is never stored.
 */
public enum BankPreset {
    /** Revolut's account statement CSV export ({@code Type,Product,Started Date,...}). */
    REVOLUT,
    /** Revolut's report (summaries and transaction tables per account), Italian or English. */
    REVOLUT_REPORT,
    /** Trade Republic's transaction export CSV. */
    TRADE_REPUBLIC,
    /** Any bank: the user maps the columns in a saved mapping. */
    GENERIC,
    /** Upload only: the first built-in format that recognises the file reads it. */
    AUTO
}
