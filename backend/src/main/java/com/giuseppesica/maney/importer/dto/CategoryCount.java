package com.giuseppesica.maney.importer.dto;

/** A category label found in the file ("📈 Investimenti" or "📈 Investimenti › PAC") and how many rows use it. */
public record CategoryCount(String label, int rows) {}
