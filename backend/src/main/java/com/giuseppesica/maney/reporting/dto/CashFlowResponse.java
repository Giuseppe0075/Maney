package com.giuseppesica.maney.reporting.dto;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.util.List;

/**
 * Income and expenses per month and category in EUR (docs/phase-4-reporting.md, {@code GET /reports/cash-flow}).
 * Every {@code amounts} list and every per-month list of {@link Totals} aligns with {@code months}.
 */
public record CashFlowResponse(String currency, List<String> months, Totals totals, List<CategoryRow> categories) {

    /** {@code savingsRate} entries are null for months without income. */
    public record Totals(
            List<BigDecimal> income,
            List<BigDecimal> expense,
            List<BigDecimal> net,
            List<BigDecimal> savingsRate,
            BigDecimal incomeTotal,
            BigDecimal expenseTotal,
            BigDecimal netTotal,
            BigDecimal savingsRateTotal) {}

    /**
     * One side of a top-level category: its INCOME (amounts ≥ 0) or its EXPENSE (≤ 0). A category with both has two
     * rows, never offset against each other. {@code categoryId} null groups the uncategorized transactions.
     */
    public record CategoryRow(
            TransactionKind kind,
            Long categoryId,
            String name,
            String emoji,
            List<BigDecimal> amounts,
            BigDecimal total,
            List<SubcategoryRow> subcategories) {}

    /** A subcategory; {@code categoryId} null is "other": transactions on the parent category itself. */
    public record SubcategoryRow(
            Long categoryId, String name, String emoji, List<BigDecimal> amounts, BigDecimal total) {}
}
