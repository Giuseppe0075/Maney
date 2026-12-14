package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.RowError;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A bank statement read by a {@link StatementAdapter}: the generic shape the rest of the import works with.
 *
 * @param errors rows that could not be read, and warnings (rows staged or left out anyway)
 * @param rowsRead the non-blank data rows
 * @param rowsSkipped rows left out on purpose (a state to skip, a trade...); each format says why in a warning, except
 *     the state filter of a column mapping, as before
 * @param accountIban the statement's own IBAN when the file says it (upper case, no spaces), else null
 * @param closingBalance the closing balance when the file states it, with its date; else null (the import then uses
 *     the balance of the latest row)
 */
public record Statement(
        List<StatementRow> rows,
        List<RowError> errors,
        int rowsRead,
        int rowsSkipped,
        String accountIban,
        BigDecimal closingBalance,
        LocalDate closingDate) {

    public Statement {
        rows = List.copyOf(rows);
        errors = List.copyOf(errors);
    }

    public Statement(List<StatementRow> rows, List<RowError> errors, int rowsRead, int rowsSkipped) {
        this(rows, errors, rowsRead, rowsSkipped, null, null, null);
    }
}
