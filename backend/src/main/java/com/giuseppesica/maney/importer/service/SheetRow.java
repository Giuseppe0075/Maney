package com.giuseppesica.maney.importer.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * One movement read from the "Log Entrate/Uscite" tab. {@code amount} is positive; {@code from}/{@code to} are
 * account names (expense: from only, income: to only, transfer: both). {@code tracked} is the sheet's
 * "Tracciamento in Entrate/Uscite" choice, null when the cell is empty.
 */
record SheetRow(
        long row,
        String timestamp,
        LocalDate date,
        BigDecimal amount,
        String from,
        String to,
        String category,
        String subcategory,
        String note,
        Boolean tracked,
        List<String> tags) {}
