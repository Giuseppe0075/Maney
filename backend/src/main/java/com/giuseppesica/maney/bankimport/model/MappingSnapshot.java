package com.giuseppesica.maney.bankimport.model;

/** The mapping an import was read with, copied at upload time. {@code mappingId} is null for a preset. */
public record MappingSnapshot(Long mappingId, String name, BankPreset preset, MappingSettings settings) {}
