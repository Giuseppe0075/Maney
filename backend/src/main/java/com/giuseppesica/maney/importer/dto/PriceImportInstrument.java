package com.giuseppesica.maney.importer.dto;

import java.time.LocalDate;

/** The valid rows of a price import for one instrument (stored or skipped): their date range and count. */
public record PriceImportInstrument(String isin, String name, LocalDate from, LocalDate to, int rows) {}
