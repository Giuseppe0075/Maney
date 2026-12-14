package com.giuseppesica.maney.bankimport.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * How to read a bank's CSV. Columns are named by their header text (case-insensitive). The amount is either one signed
 * column ({@code amountColumn}) or separate debit/credit columns (amount = |credit| − |debit|); a fee column is
 * subtracted from it. Rows whose {@code stateColumn} value is in {@code skipStates}, or not in {@code keepStates} when
 * that is set, are left out. {@code headerRow} is the 1-based line of the header (default 1). {@code dateFormat} is a
 * {@link java.time.format.DateTimeFormatter} pattern; a time part is read and dropped.
 */
public record MappingSettings(
        @NotNull @Size(min = 1, max = 1) String delimiter,

        @NotNull @Pattern(regexp = "[.,]", message = "must be . or ,")
        String decimalSeparator,

        @NotBlank @Size(max = 50) String dateFormat,
        @Positive Integer headerRow,
        @NotBlank @Size(max = 100) String dateColumn,
        @Size(max = 100) String amountColumn,
        @Size(max = 100) String debitColumn,
        @Size(max = 100) String creditColumn,
        @Size(max = 100) String descriptionColumn,
        @Size(max = 100) String counterpartyColumn,
        @Size(max = 100) String currencyColumn,
        @Size(max = 100) String feeColumn,
        @Size(max = 100) String stateColumn,
        @Size(max = 20) List<@NotBlank @Size(max = 50) String> skipStates,
        @Size(max = 20) List<@NotBlank @Size(max = 50) String> keepStates,
        @Size(max = 100) String externalIdColumn,
        @Size(max = 100) String balanceColumn,
        Boolean invertSign) {

    public int headerRowOrDefault() {
        return headerRow == null ? 1 : headerRow;
    }

    public List<String> skipStatesOrEmpty() {
        return skipStates == null ? List.of() : skipStates;
    }

    public List<String> keepStatesOrEmpty() {
        return keepStates == null ? List.of() : keepStates;
    }
}
