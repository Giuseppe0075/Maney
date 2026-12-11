package com.giuseppesica.maney.bankimport.model;

/** A file row that could not be staged; {@code row} is its record number in the file. */
public record RowError(long row, String message) {}
