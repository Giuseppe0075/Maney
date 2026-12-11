package com.giuseppesica.maney.bankimport.dto;

import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.MappingSettings;

public record BankMappingResponse(Long id, String name, Long accountId, BankPreset preset, MappingSettings settings) {}
