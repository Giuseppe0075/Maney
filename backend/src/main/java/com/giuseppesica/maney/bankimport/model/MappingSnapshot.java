package com.giuseppesica.maney.bankimport.model;

/**
 * How an import was read, copied at upload time. {@code mappingId} is null for a built-in format. {@code preset} is
 * the format actually used (GENERIC for a saved mapping, the detected one for an automatic upload); imports made before
 * the statement adapters may have a saved mapping's starting preset there, or null. {@code settings} is null for the
 * formats that are not read with column settings (REVOLUT_REPORT, TRADE_REPUBLIC).
 */
public record MappingSnapshot(Long mappingId, String name, BankPreset preset, MappingSettings settings) {

    /**
     * The format the import was read with: GENERIC for a saved mapping (older imports kept the mapping's starting
     * preset in {@code preset}), else {@code preset}, else GENERIC.
     */
    public BankPreset format() {
        return mappingId != null || preset == null ? BankPreset.GENERIC : preset;
    }
}
