package com.giuseppesica.maney.importer.dto;

/** A problem with one row; {@code row} is the spreadsheet row number. */
public record RowIssue(long row, String message) {}
