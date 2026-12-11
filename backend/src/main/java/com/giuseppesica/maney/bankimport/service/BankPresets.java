package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.MappingSettings;
import java.util.List;

/** The settings of the built-in presets. GENERIC has none: the user maps the columns in a saved mapping. */
public final class BankPresets {

    /**
     * Revolut's statement: {@code Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance},
     * dates like {@code 2026-12-08 10:28:16}, a decimal point. Booked on the completed date; only COMPLETED rows;
     * amount − fee (the fee is positive when charged).
     */
    public static final MappingSettings REVOLUT = new MappingSettings(
            ",",
            ".",
            "yyyy-MM-dd HH:mm:ss",
            1,
            "Completed Date",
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

    /** The preset's settings, or null for GENERIC. */
    public static MappingSettings settings(BankPreset preset) {
        return switch (preset) {
            case REVOLUT -> REVOLUT;
            case GENERIC -> null;
        };
    }
}
