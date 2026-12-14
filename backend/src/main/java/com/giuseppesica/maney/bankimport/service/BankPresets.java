package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.MappingSettings;
import java.util.List;

/** The column settings of the built-in presets that have them (only REVOLUT). */
public final class BankPresets {

    /**
     * Revolut's statement: {@code Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance},
     * dates like {@code 2026-12-08 10:28:16}, a decimal point. Booked on the started date (when the user paid, as the
     * app shows it; the completed date is when Revolut settled it); only COMPLETED rows;
     * amount − fee (the fee is positive when charged).
     */
    public static final MappingSettings REVOLUT = new MappingSettings(
            ",",
            ".",
            "yyyy-MM-dd HH:mm:ss",
            1,
            "Started Date",
            "Amount",
            null,
            null,
            "Description",
            null,
            "Currency",
            "Fee",
            "State",
            null,
            List.of("COMPLETED"),
            null,
            "Balance",
            null);

    private BankPresets() {}

    /**
     * The preset's column settings, or null for the formats read without them: GENERIC (the user maps the columns),
     * REVOLUT_REPORT and TRADE_REPUBLIC (adapters of their own), AUTO (a request value).
     */
    public static MappingSettings settings(BankPreset preset) {
        return switch (preset) {
            case REVOLUT -> REVOLUT;
            case REVOLUT_REPORT, TRADE_REPUBLIC, GENERIC, AUTO -> null;
        };
    }
}
