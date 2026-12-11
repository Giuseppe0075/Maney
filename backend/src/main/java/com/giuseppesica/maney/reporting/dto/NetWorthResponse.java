package com.giuseppesica.maney.reporting.dto;

import com.giuseppesica.maney.ledger.model.AccountType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Current net worth in EUR (docs/phase-4-reporting.md, {@code GET /reports/net-worth}). */
public record NetWorthResponse(
        LocalDate date,
        String currency,
        Instant lastQuoteAt,
        boolean refreshing,
        BigDecimal total,
        BigDecimal totalNetOfTax,
        Liquidity liquidity,
        Investments investments,
        OtherAssets otherAssets,
        List<AllocationEntry> allocation) {

    public NetWorthResponse withRefreshing(boolean refreshing) {
        return new NetWorthResponse(
                date,
                currency,
                lastQuoteAt,
                refreshing,
                total,
                totalNetOfTax,
                liquidity,
                investments,
                otherAssets,
                allocation);
    }

    public record Liquidity(BigDecimal total, List<AccountBalance> accounts) {}

    /** {@code balanceEur} is null when the account's currency has no FX rate; it is then left out of the total. */
    public record AccountBalance(
            Long accountId,
            String name,
            AccountType type,
            String currency,
            BigDecimal balance,
            BigDecimal balanceEur) {}

    /** Sums of the positions that have a value; {@code missingPrices} counts the open positions that have none. */
    public record Investments(
            BigDecimal marketValue,
            BigDecimal costBasis,
            BigDecimal unrealizedGain,
            BigDecimal estimatedTax,
            int missingPrices) {}

    public record OtherAssets(BigDecimal total, List<OtherAsset> items) {}

    /** {@code value} in EUR; null when the asset's currency has no FX rate (then not summed). */
    public record OtherAsset(Long id, String name, BigDecimal value) {}

    /** {@code pct} is a fraction of the total with 4 decimals; null when the total is zero. */
    public record AllocationEntry(String key, BigDecimal value, BigDecimal pct) {}
}
