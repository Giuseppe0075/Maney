package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.MappingSettings;

/** A built-in preset; {@code settings} is null for GENERIC, whose columns the user maps in a saved mapping. */
public record PresetResponse(BankPreset preset, MappingSettings settings) {}
