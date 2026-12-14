package com.giuseppesica.maney.bankimport.dto;

/**
 * The answer of {@code POST /api/bank-imports/{id}/suggest}: the import afterwards; how many rows were asked about,
 * how many got a category from Jev, how many requests failed, and how many rows were not asked because the call ran out
 * of time ({@code notAsked}: unchanged, ask again); {@code problem} says in English why Jev could not be used (a
 * refused key or request, the deadline, or every request failed), else null.
 */
public record SuggestResponse(
        BankImportResponse bankImport, int asked, int suggested, int failed, int notAsked, String problem) {}
