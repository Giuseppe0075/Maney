package com.giuseppesica.maney.importer.dto;

/** A "Storico Patrimonio" instrument column and the instrument it was matched to. */
public record NetWorthColumn(String column, Long instrumentId, String name) {}
