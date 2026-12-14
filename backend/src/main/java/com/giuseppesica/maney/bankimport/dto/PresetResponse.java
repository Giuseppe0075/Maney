package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.MappingSettings;

/**
 * A built-in format; {@code settings} (the column settings) is set for REVOLUT only: null for GENERIC, whose columns the
 * user maps in a saved mapping, and for REVOLUT_REPORT and TRADE_REPUBLIC, which are not read with columns settings.
 */
public record PresetResponse(BankPreset preset, MappingSettings settings) {}
