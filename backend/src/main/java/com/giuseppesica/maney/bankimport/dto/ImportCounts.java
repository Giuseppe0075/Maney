package com.giuseppesica.maney.bankimport.dto;

/** Staged rows by status. */
public record ImportCounts(int total, int pending, int accepted, int skipped, int duplicates) {}
